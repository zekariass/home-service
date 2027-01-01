package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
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
import com.homeservice.api.shared.money.Money;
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
