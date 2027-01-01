package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.billing.BillingFixtures;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.NewInvoiceLine;
import com.homeservice.api.fulfilment.FulfilmentTestData;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Every module's {@link TimelineSource} on main, asked as communications asks them: a record is
 * visible only to staff holding its module's view permission in its own market, and a record's related
 * records come from the modules that know them (billing's invoices of an agreement, scheduling's
 * occurrences). Fake data only.
 */
@IntegrationTest
class TimelineSourcesIntegrationTest {

	static final Instant NOW = Instant.parse("2028-11-01T07:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TimelineRecords records;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	final List<UUID> offerVersions = new ArrayList<>();

	IdentityTestData identity;

	BillingFixtures billing;

	FulfilmentTestData visits;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.visits = new FulfilmentTestData(this.context);
	}

	@AfterEach
	void tearDown() {
		if (!this.offerVersions.isEmpty()) {
			this.jdbc.sql("DELETE FROM offer_versions WHERE id IN (:ids)").param("ids", this.offerVersions).update();
		}
		this.billing.deleteCreated();
		this.visits.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void anAgreementsRelatedRecordsAreItsOccurrencesAndItsInvoicesEachVisibleWithItsOwnPermission() {
		AgreementView order = this.billing.oneTimeOrder(LocalDate.of(2028, 11, 20), BillingFixtures.PAYER);
		InvoiceView invoice = BillingFixtures.inEthiopia(() -> this.invoices.createDraft(order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("200.00", "ETB"))), BillingFixtures.STAFF,
				"test"));
		UUID occurrence = BillingFixtures.inEthiopia(() -> this.agreements.occurrences(order.id())).getFirst().id();
		RecordRef agreementRef = RecordRef.of("scheduling.agreement", order.id());
		RecordRef invoiceRef = RecordRef.of("billing.invoice", invoice.id());
		RecordRef occurrenceRef = RecordRef.of("scheduling.occurrence", occurrence);
		UUID both = staff("ET", "scheduling.view-agreements", "billing.view-invoices");
		UUID schedulingOnly = staff("ET", "scheduling.view-agreements");

		List<RecordRef> related = as(both, "ET", () -> this.records.related(agreementRef).records());
		assertThat(related).contains(invoiceRef, occurrenceRef);
		assertThat(as(both, "ET", () -> this.records.visibleRelated(agreementRef, both).records())).contains(invoiceRef,
				occurrenceRef);
		assertThat(as(schedulingOnly, "ET", () -> this.records.visibleRelated(agreementRef, schedulingOnly).records()))
			.contains(occurrenceRef)
			.doesNotContain(invoiceRef);
		assertThat(as(both, "ET", () -> this.records.related(invoiceRef).records())).isEmpty();

		assertThat(as(both, "ET", () -> this.records.canView(invoiceRef, both))).isTrue();
		assertThat(as(schedulingOnly, "ET", () -> this.records.canView(invoiceRef, schedulingOnly))).isFalse();
		assertThat(as(schedulingOnly, "ET", () -> this.records.canView(agreementRef, schedulingOnly))).isTrue();
		assertThat(as(both, "ET", () -> this.records.canView(RecordRef.of("billing.invoice", UuidV7.next()), both)))
			.isFalse();
	}

	@Test
	void aRecordOfAnotherMarketIsNeverVisible() {
		AgreementView order = this.billing.oneTimeOrder(LocalDate.of(2028, 11, 21), BillingFixtures.PAYER);
		RecordRef agreementRef = RecordRef.of("scheduling.agreement", order.id());
		UUID everywhere = staff(List.of("ET", "UG"), "scheduling.view-agreements");

		assertThat(as(everywhere, "ET", () -> this.records.canView(agreementRef, everywhere))).isTrue();
		assertThat(as(everywhere, "UG", () -> this.records.canView(agreementRef, everywhere))).isFalse();
		assertThat(as(everywhere, "UG", () -> this.records.related(agreementRef).records())).isEmpty();
	}

	/**
	 * Each source's JDBC queries name the current market themselves (they are not scoped by Hibernate):
	 * every record is visible, with its related records, in its own market, and neither in another one,
	 * to a staff user holding every view permission in both.
	 */
	@Test
	void everySourceAnswersOnlyInTheRecordsOwnMarket() {
		UUID occurrence = this.visits.occurrence(UuidV7.next(), UuidV7.next(), NOW.plus(Duration.ofDays(2)),
				Duration.ofHours(3));
		UUID assignment = this.visits.team(occurrence, this.visits.provider(UuidV7.next(), "Example"))
			.leadAssignmentId();
		UUID agreement = BillingFixtures.inEthiopia(() -> this.agreements.occurrence(occurrence)).agreementId();
		UUID offer = this.jdbc.sql("SELECT offer_id FROM agreements WHERE id = :id")
			.param("id", agreement)
			.query(UUID.class)
			.single();
		UUID request = this.jdbc.sql("SELECT request_id FROM offers WHERE id = :id")
			.param("id", offer)
			.query(UUID.class)
			.single();
		UUID everywhere = staff(List.of("ET", "UG"), "scheduling.view-agreements", "booking.view-requests",
				"billing.view-invoices", "assignment.view-assignments");
		UUID version = acceptedOfferVersion(offer, agreement, everywhere);
		AgreementView order = this.billing.oneTimeOrder(LocalDate.of(2028, 11, 22), BillingFixtures.PAYER);
		InvoiceView invoice = BillingFixtures.inEthiopia(() -> this.invoices.createDraft(order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("200.00", "ETB"))), BillingFixtures.STAFF,
				"test"));
		RecordRef requestRef = RecordRef.of("booking.request", request);
		RecordRef versionRef = RecordRef.of("booking.offer-version", version);
		RecordRef agreementRef = RecordRef.of("scheduling.agreement", agreement);
		RecordRef occurrenceRef = RecordRef.of("scheduling.occurrence", occurrence);
		RecordRef assignmentRef = RecordRef.of("assignment.assignment", assignment);
		RecordRef orderRef = RecordRef.of("scheduling.agreement", order.id());
		RecordRef invoiceRef = RecordRef.of("billing.invoice", invoice.id());

		for (RecordRef ref : List.of(requestRef, versionRef, agreementRef, occurrenceRef, assignmentRef, invoiceRef)) {
			assertThat(as(everywhere, "ET", () -> this.records.canView(ref, everywhere))).as("ET %s", ref).isTrue();
			assertThat(as(everywhere, "UG", () -> this.records.canView(ref, everywhere))).as("UG %s", ref).isFalse();
		}
		assertThat(as(everywhere, "ET", () -> this.records.related(requestRef).records())).contains(versionRef,
				agreementRef);
		assertThat(as(everywhere, "ET", () -> this.records.related(occurrenceRef).records())).contains(assignmentRef);
		assertThat(as(everywhere, "ET", () -> this.records.related(orderRef).records())).contains(invoiceRef);
		for (RecordRef ref : List.of(requestRef, occurrenceRef, agreementRef, orderRef)) {
			assertThat(as(everywhere, "UG", () -> this.records.related(ref).records())).as("UG %s", ref).isEmpty();
		}
	}

	@Test
	void aProviderIsCheckedThroughTheProviderModule() {
		UUID provider = this.visits.provider(UuidV7.next(), "Example");
		RecordRef providerRef = RecordRef.of("provider.provider", provider);
		UUID viewer = staff("ET", "provider.view-providers");
		UUID other = staff("ET", "scheduling.view-agreements");

		assertThat(as(viewer, "ET", () -> this.records.canView(providerRef, viewer))).isTrue();
		assertThat(as(other, "ET", () -> this.records.canView(providerRef, other))).isFalse();
		assertThat(as(viewer, "ET", () -> this.records.canView(RecordRef.of("provider.provider", UuidV7.next()),
				viewer))).isFalse();
	}

	/** An ACCEPTED offer version of the offer, with its status history (booking's row, by SQL). */
	private UUID acceptedOfferVersion(UUID offerId, UUID agreementId, UUID staffUserId) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into offer_versions (id, market_id, offer_id, number, status, agreement_kind, service_code,
				    variant_code, schedule, time_zone, form_number, form_version_id, answers, conditions,
				    price_snapshot_id, inclusions, exclusions, policies, provider_arrangement, created_by_staff_id,
				    accepted_at, agreement_id, invoice_id, version, created_at, updated_at)
				values (:id, :market, :offer, 1, 'ACCEPTED', 'ONE_TIME_ORDER', 'house-cleaning', 'deep', '{}',
				    'Africa/Addis_Ababa', 1, :any, '{}', '', :any, '[]', '[]', '[]', 'TO_BE_ASSIGNED', :any, :now,
				    :agreement, :any, 0, :now, :now)""")
			.param("id", id)
			.param("market", FulfilmentTestData.ETHIOPIA)
			.param("offer", offerId)
			.param("any", UuidV7.next())
			.param("agreement", agreementId)
			.param("now", Timestamp.from(NOW))
			.update();
		this.offerVersions.add(id);
		MarketScope.run(FulfilmentTestData.ETHIOPIA,
				() -> this.transactions.executeWithoutResult(tx -> this.history.recordTransition(
						new StatusChange("booking.offer-version", id, FulfilmentTestData.ETHIOPIA, null, "ACCEPTED",
								"TEST_SETUP", Actor.staff(staffUserId.toString()), "test", null, NOW))));
		return id;
	}

	private UUID staff(String market, String... permissions) {
		return staff(List.of(market), permissions);
	}

	private UUID staff(List<String> markets, String... permissions) {
		return this.identity.staffUser("test-sources-" + UuidV7.next(), markets, permissions);
	}

	private <T> T as(UUID staffUserId, String market, Supplier<T> work) {
		return this.identity.asStaff(staffUserId, market, NOW, work);
	}

}
