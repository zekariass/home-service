package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ADDIS_ABABA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ETHIOPIA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.PAYER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.VISIT_PRICE;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.scheduling.agreement.InvalidJobDetailsException.Reason;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;

/**
 * The job-details snapshot on the agreement (Plan P1.SL2) against the real database and the seeded
 * Ethiopia catalogue (the illustrative {@code house-cleaning} service, risk tier {@code standard},
 * variants {@code regular} and {@code deep}): stored and read back exactly, its risk tier taken
 * from the catalogue, immutable, unknown for an agreement without one, market-scoped, and checked
 * by the database's named constraints.
 * <p>
 * Every first name and note here is fake.
 */
@IntegrationTest
class JobDetailsIntegrationTest {

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final String FAKE_FIRST_NAME = "Examplename";

	static final String FAKE_NOTES = "Example note: the gate is the green one, please ring twice.";

	@Autowired
	AgreementService agreements;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	SchedulingFixtures fixtures;

	String policyKey;

	final List<UUID> rawRows = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		this.policyKey = SchedulingFixtures.freshPolicyKey();
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		for (UUID id : this.rawRows) {
			this.jdbc.sql("DELETE FROM agreements WHERE id = :id").param("id", id).update();
		}
		this.clock.useSystemTime();
	}

	static NewJobDetails deepClean() {
		return new NewJobDetails("house-cleaning", "deep", FAKE_FIRST_NAME, FAKE_NOTES);
	}

	NewAgreement oneTimeOrder(@Nullable NewJobDetails details) {
		return oneTimeOrder(UuidV7.next(), details);
	}

	NewAgreement oneTimeOrder(UUID offerId, @Nullable NewJobDetails details) {
		return new NewAgreement(offerId, 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER, null, this.policyKey,
				ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null, null, details);
	}

	AgreementView create(NewAgreement agreement) {
		return this.fixtures
			.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(agreement, CUSTOMER, "customer-app")));
	}

	// --- Stored and read back ---

	@Test
	void theSnapshotIsStoredAndReadBackUnchangedWithTheCataloguesRiskTier() {
		AgreementView agreement = create(oneTimeOrder(deepClean()));

		AgreedServiceView service = inEthiopia(() -> this.agreements.agreedService(agreement.id())).orElseThrow();
		JobCardView card = inEthiopia(() -> this.agreements.jobCard(agreement.id())).orElseThrow();

		assertThat(service).isEqualTo(new AgreedServiceView(agreement.id(), "house-cleaning", "deep", "standard", NOW));
		assertThat(card).isEqualTo(new JobCardView(agreement.id(), FAKE_FIRST_NAME, FAKE_NOTES, NOW));
		assertThat(inEthiopia(() -> this.agreements.agreedServices(List.of(agreement.id()))))
			.containsExactly(Map.entry(agreement.id(), service));
		assertThat(inEthiopia(() -> this.agreements.jobCards(List.of(agreement.id()))))
			.containsExactly(Map.entry(agreement.id(), card));
	}

	@Test
	void textIsKeptExactlyAsGivenToTheLastCharacter() {
		String name = "ኤ".repeat(99) + "x";
		String notes = "Example:\n  line two, trailing space " + "ማ".repeat(960);
		AgreementView agreement = create(oneTimeOrder(new NewJobDetails("house-cleaning", "regular", name, notes)));

		JobCardView card = inEthiopia(() -> this.agreements.jobCard(agreement.id())).orElseThrow();

		assertThat(card.recipientFirstName()).isEqualTo(name);
		assertThat(card.customerNotes()).isEqualTo(notes);
		assertThat(inEthiopia(() -> this.agreements.agreedService(agreement.id())).orElseThrow().variantCode())
			.isEqualTo("regular");
	}

	@Test
	void aJobCardWithoutAFirstNameOrNotesIsStillKnown() {
		AgreementView agreement = create(oneTimeOrder(new NewJobDetails("house-cleaning", "deep", null, "  ")));

		assertThat(inEthiopia(() -> this.agreements.jobCard(agreement.id())))
			.contains(new JobCardView(agreement.id(), null, null, NOW));
		assertThat(this.jdbc.sql("""
				SELECT count(*) FROM agreements
				WHERE id = :id AND recipient_first_name IS NULL AND customer_notes IS NULL AND service_code IS NOT NULL
				""").param("id", agreement.id()).query(Long.class).single()).isOne();
	}

	@Test
	void theJobDetailsAndTheServiceLocationAreIndependentSnapshots() {
		AgreementView agreement = create(oneTimeOrder(deepClean()));
		NewAgreement withBoth = new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER, null,
				this.policyKey, ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null, new NewServiceLocation(ServiceLocationIntegrationTest.fakeAddress(),
						ServiceLocationIntegrationTest.BOLE_ZONE),
				deepClean());
		AgreementView both = create(withBoth);

		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id()))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.agreedService(agreement.id()))).isPresent();
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(both.id()))).isPresent();
		assertThat(inEthiopia(() -> this.agreements.jobCard(both.id())).orElseThrow().customerNotes())
			.isEqualTo(FAKE_NOTES);
	}

	// --- Refused services and variants ---

	@Test
	void aServiceTheMarketHasNoActiveOneOfIsRefusedAndNoAgreementIsMade() {
		NewAgreement order = oneTimeOrder(new NewJobDetails("no-such-service", "deep", FAKE_FIRST_NAME, FAKE_NOTES));

		assertThatExceptionOfType(InvalidJobDetailsException.class).isThrownBy(() -> create(order))
			.extracting(InvalidJobDetailsException::reason)
			.isEqualTo(Reason.SERVICE_NOT_ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	@Test
	void aVariantTheServiceHasNoActiveOneOfIsRefusedAndNoAgreementIsMade() {
		NewAgreement order = oneTimeOrder(new NewJobDetails("house-cleaning", "no-such-variant", null, null));

		assertThatExceptionOfType(InvalidJobDetailsException.class).isThrownBy(() -> create(order))
			.extracting(InvalidJobDetailsException::reason)
			.isEqualTo(Reason.VARIANT_NOT_ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	@Test
	void anotherMarketsCatalogueIsNotUsed() {
		// Uganda has no house-cleaning service: the service is looked up in the caller's market only.
		NewAgreement order = oneTimeOrder(deepClean());

		assertThatExceptionOfType(InvalidJobDetailsException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA,
					() -> this.agreements.createFromAcceptedOffer(order, CUSTOMER, "customer-app")))
			.extracting(InvalidJobDetailsException::reason)
			.isEqualTo(Reason.SERVICE_NOT_ACTIVE);
	}

	// --- Immutable ---

	@Test
	void acceptingTheSameOfferAgainWithTheSameDetailsReturnsTheAgreementUnchanged() {
		UUID offerId = UuidV7.next();
		AgreementView first = create(oneTimeOrder(offerId, deepClean()));
		this.clock.fixAt(NOW.plusSeconds(60));

		AgreementView again = create(oneTimeOrder(offerId, deepClean()));

		assertThat(again.id()).isEqualTo(first.id());
		assertThat(inEthiopia(() -> this.agreements.agreedService(first.id())).orElseThrow().takenAt()).isEqualTo(NOW);
	}

	@Test
	void theSnapshotCannotBeChangedByAcceptingTheOfferAgainWithOtherNotes() {
		UUID offerId = UuidV7.next();
		AgreementView agreement = create(oneTimeOrder(offerId, deepClean()));

		assertThatExceptionOfType(OfferAlreadyAgreedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(
					oneTimeOrder(offerId, new NewJobDetails("house-cleaning", "deep", FAKE_FIRST_NAME,
							"Example note: another gate")),
					CUSTOMER, "customer-app")))
			.withMessageContaining("job details")
			.withMessageNotContaining("Example");
		assertThat(inEthiopia(() -> this.agreements.jobCard(agreement.id())).orElseThrow().customerNotes())
			.isEqualTo(FAKE_NOTES);
	}

	@Test
	void anAgreementMadeWithoutJobDetailsCannotGetThemLater() {
		UUID offerId = UuidV7.next();
		AgreementView agreement = create(oneTimeOrder(offerId, null));

		assertThatExceptionOfType(OfferAlreadyAgreedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements
				.createFromAcceptedOffer(oneTimeOrder(offerId, deepClean()), CUSTOMER, "customer-app")))
			.withMessageContaining("job details");
		assertThat(inEthiopia(() -> this.agreements.agreedService(agreement.id()))).isEmpty();
	}

	@Test
	void theDatabaseRefusesToChangeTheSnapshotButNotTheRestOfTheAgreement() {
		AgreementView agreement = create(oneTimeOrder(deepClean()));

		for (String change : List.of("service_code = 'garden-care'", "variant_code = 'regular'",
				"risk_tier_code = 'enhanced-safeguarding'", "recipient_first_name = 'Othername'",
				"recipient_first_name = NULL", "customer_notes = 'Example: other notes'", "customer_notes = NULL",
				"job_details_taken_at = job_details_taken_at + interval '1 second'",
				"service_code = NULL, variant_code = NULL, risk_tier_code = NULL, recipient_first_name = NULL, "
						+ "customer_notes = NULL, job_details_taken_at = NULL")) {
			assertRefusedByTheTrigger(change, agreement.id());
		}
		AgreementView active = inEthiopia(() -> this.agreements.transition(agreement.id(),
				AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		assertThat(active.status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.jobCard(agreement.id())))
			.contains(new JobCardView(agreement.id(), FAKE_FIRST_NAME, FAKE_NOTES, NOW));
	}

	@Test
	void theDatabaseRefusesToAddASnapshotToAnAgreementMadeWithoutOneButNotItsOtherChanges() {
		AgreementView agreement = create(oneTimeOrder(null));

		assertRefusedByTheTrigger("service_code = 'house-cleaning', variant_code = 'deep', risk_tier_code = 'standard', "
				+ "job_details_taken_at = now()", agreement.id());
		AgreementView active = inEthiopia(() -> this.agreements.transition(agreement.id(),
				AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		assertThat(active.status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.agreedService(agreement.id()))).isEmpty();
	}

	/** The trigger's own refusal: SQLSTATE 23001 (restrict_violation) with its message. */
	private void assertRefusedByTheTrigger(String change, UUID agreementId) {
		assertThatExceptionOfType(DataIntegrityViolationException.class).as(change)
			.isThrownBy(() -> this.jdbc.sql("UPDATE agreements SET " + change + " WHERE id = :id")
				.param("id", agreementId)
				.update())
			.satisfies(refused -> {
				assertThat(refused.getMostSpecificCause()).isInstanceOf(SQLException.class)
					.hasMessageContaining("the job-details snapshot never changes");
				assertThat(((SQLException) refused.getMostSpecificCause()).getSQLState()).isEqualTo("23001");
			});
	}

	// --- The database's checks on the columns ---

	@Test
	void theDatabaseAcceptsAFullSnapshotAndOneWithoutFirstNameOrNotes() {
		insertRaw("'house-cleaning'", "'deep'", "'standard'", "'Examplename'", "'Example notes'", "now()");
		insertRaw("'house-cleaning'", "'deep'", "'standard'", "NULL", "NULL", "now()");
		insertRaw("NULL", "NULL", "NULL", "NULL", "NULL", "NULL");
	}

	@Test
	void theDatabaseRefusesAPartialSnapshot() {
		assertRefusedByConstraint("agreements_job_details_all_or_none",
				() -> insertRaw("'house-cleaning'", "NULL", "'standard'", "NULL", "NULL", "now()"));
		assertRefusedByConstraint("agreements_job_details_all_or_none",
				() -> insertRaw("'house-cleaning'", "'deep'", "NULL", "NULL", "NULL", "now()"));
		assertRefusedByConstraint("agreements_job_details_all_or_none",
				() -> insertRaw("'house-cleaning'", "'deep'", "'standard'", "NULL", "NULL", "NULL"));
		// The personal fields only ever come with the rest of the snapshot.
		assertRefusedByConstraint("agreements_job_details_all_or_none",
				() -> insertRaw("NULL", "NULL", "NULL", "'Examplename'", "NULL", "NULL"));
		assertRefusedByConstraint("agreements_job_details_all_or_none",
				() -> insertRaw("NULL", "NULL", "NULL", "NULL", "'Example notes'", "NULL"));
	}

	@Test
	void theDatabaseRefusesCodesThatAreNotCatalogueCodes() {
		String tooLong = "'" + "a".repeat(61) + "'";
		for (String bad : List.of("'House-cleaning'", "'house_cleaning'", "''", tooLong)) {
			assertRefusedByConstraint("agreements_service_code_format",
					() -> insertRaw(bad, "'deep'", "'standard'", "NULL", "NULL", "now()"));
			assertRefusedByConstraint("agreements_variant_code_format",
					() -> insertRaw("'house-cleaning'", bad, "'standard'", "NULL", "NULL", "now()"));
			assertRefusedByConstraint("agreements_risk_tier_code_format",
					() -> insertRaw("'house-cleaning'", "'deep'", bad, "NULL", "NULL", "now()"));
		}
	}

	@Test
	void theDatabaseRefusesABlankOrTooLongFirstNameOrNotes() {
		assertRefusedByConstraint("agreements_recipient_first_name_length",
				() -> insertRaw("'house-cleaning'", "'deep'", "'standard'", "'  '", "NULL", "now()"));
		assertRefusedByConstraint("agreements_recipient_first_name_length",
				() -> insertRaw("'house-cleaning'", "'deep'", "'standard'", "repeat('x', 101)", "NULL", "now()"));
		assertRefusedByConstraint("agreements_customer_notes_length",
				() -> insertRaw("'house-cleaning'", "'deep'", "'standard'", "NULL", "''", "now()"));
		assertRefusedByConstraint("agreements_customer_notes_length",
				() -> insertRaw("'house-cleaning'", "'deep'", "'standard'", "NULL", "repeat('y', 1001)", "now()"));
		// At the limits, in characters: 100 and 1000 Ethiopic letters are accepted.
		insertRaw("'house-cleaning'", "'deep'", "'standard'", "repeat('ኤ', 100)", "repeat('ማ', 1000)", "now()");
	}

	private static void assertRefusedByConstraint(String constraint, Runnable insert) {
		assertThatExceptionOfType(DataIntegrityViolationException.class).as(constraint)
			.isThrownBy(insert::run)
			.withMessageContaining("\"" + constraint + "\"");
	}

	// --- Unknown for an agreement without one ---

	@Test
	void anAgreementWithoutASnapshotHasUnknownJobDetails() {
		AgreementView without = create(oneTimeOrder(null));
		AgreementView with = create(oneTimeOrder(deepClean()));

		assertThat(inEthiopia(() -> this.agreements.agreedService(without.id()))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.jobCard(without.id()))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.agreedServices(List.of(without.id(), with.id()))))
			.containsOnlyKeys(with.id());
		assertThat(inEthiopia(() -> this.agreements.jobCards(List.of(without.id(), with.id()))))
			.containsOnlyKeys(with.id());
	}

	@SuppressWarnings("deprecation")
	@Test
	void theConstructorsOfEarlierTasksMakeAnAgreementWithoutJobDetails() {
		AgreementView legacy = create(new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER,
				null, this.policyKey, ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null));
		AgreementView located = create(new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER,
				null, this.policyKey, ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null, new NewServiceLocation(ServiceLocationIntegrationTest.fakeAddress(),
						ServiceLocationIntegrationTest.BOLE_ZONE)));

		assertThat(inEthiopia(() -> this.agreements.agreedServices(List.of(legacy.id(), located.id())))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(located.id()))).isPresent();
	}

	@Test
	void anUnknownAgreementIsNotFound() {
		UUID unknown = UuidV7.next();

		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.agreedService(unknown)));
		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.jobCard(unknown)));
		assertThat(inEthiopia(() -> this.agreements.agreedServices(List.of(unknown)))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.jobCards(List.of(unknown)))).isEmpty();
	}

	// --- Market scoping ---

	@Test
	void anotherMarketSeesNeitherTheSnapshotNorTheAgreement() {
		AgreementView agreement = create(oneTimeOrder(deepClean()));

		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.agreements.agreedService(agreement.id())));
		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.agreements.jobCard(agreement.id())));
		assertThat(MarketScope.call(UGANDA, () -> this.agreements.agreedServices(List.of(agreement.id())))).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> this.agreements.jobCards(List.of(agreement.id())))).isEmpty();
	}

	@Test
	void readingTheSnapshotNeedsAMarketScope() {
		AgreementView agreement = create(oneTimeOrder(deepClean()));

		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.agreedService(agreement.id()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.agreedServices(List.of(agreement.id())));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.jobCard(agreement.id()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.jobCards(List.of(agreement.id())));
	}

	/**
	 * An Ethiopia agreement row written directly, with the job-details columns given as SQL
	 * expressions (fixed test values only). A row that is accepted is deleted after the test.
	 */
	private void insertRaw(String serviceCode, String variantCode, String riskTierCode, String firstName,
			String notes, String takenAt) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				INSERT INTO agreements (id, market_id, reference, kind, status, offer_id, offer_version,
				    payer_customer_id, recipient_customer_id, policy_key, time_zone, holiday_rule,
				    agreed_price_amount, agreed_price_currency, generation_number, version, created_at, updated_at,
				    service_code, variant_code, risk_tier_code, recipient_first_name, customer_notes,
				    job_details_taken_at)
				VALUES (:id, :market, :reference, 'ONE_TIME_ORDER', 'AWAITING_PAYMENT', :offer, 1, :payer, :payer,
				    :policyKey, 'Africa/Addis_Ababa', 'KEEP', 1250.00, 'ETB', 0, 0, now(), now(),
				    %s, %s, %s, %s, %s, %s)
				""".formatted(serviceCode, variantCode, riskTierCode, firstName, notes, takenAt))
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("reference", "TJ-" + id.toString().substring(24))
			.param("offer", UuidV7.next())
			.param("payer", PAYER)
			.param("policyKey", this.policyKey)
			.update();
		this.rawRows.add(id);
	}

}
