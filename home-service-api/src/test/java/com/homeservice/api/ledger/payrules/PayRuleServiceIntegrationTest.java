package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;

/**
 * The pay book in the real application: the config type registered by the ledger module,
 * published through P0.20's maker-checker lifecycle, and evaluated by {@link PayRuleService} with
 * the seeded currencies and the markets module's holiday calendar.
 * <p>
 * Config versions are kept for good, so every test uses a fresh key and deletes nothing. Every
 * value is illustrative ({@link IllustrativePayBooks}).
 */
@IntegrationTest
class PayRuleServiceIntegrationTest {

	/** The seeded markets (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-pay-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-pay-checker"), "admin-console");

	static final Instant NOW = Instant.parse("2030-03-01T06:00:00Z");

	/** A visit at 09:00 in Addis Ababa on an ordinary Tuesday. */
	static final Instant VISIT = Instant.parse("2031-03-04T06:00:00Z");

	@Autowired
	PayRuleService payRules;

	@Autowired
	ConfigVersions versions;

	@Autowired
	@Qualifier("payBookConfigType")
	ConfigType payBookType;

	@Autowired
	TestClock clock;

	String key;

	@BeforeEach
	void freshKeyAndFixedTime() {
		this.key = "test-" + UuidV7.next();
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	// --- Done when: each earning records the pay-rule version ---

	@Test
	void payRecordsTheVersionItUsedAndKeepsItAfterANewVersionIsPublished() {
		ConfigVersion v1 = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		PayBookVersion offered = inEthiopia(() -> this.payRules.activeAt(this.key, this.clock.instant())).orElseThrow();
		assertThat(offered).isEqualTo(new PayBookVersion(v1.ref(), v1.content().hash()));

		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion v2 = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY.replace("\"60.00\"", "\"70.00\""));
		PayResult underV1 = inEthiopia(() -> this.payRules.evaluate(offered.ref(), visit(Duration.ofHours(2))));
		PayResult underV2 = inEthiopia(() -> this.payRules.evaluate(v2.ref(), visit(Duration.ofHours(2))));

		assertThat(inEthiopia(() -> this.payRules.activeAt(this.key, this.clock.instant())).orElseThrow().ref())
			.isEqualTo(v2.ref());
		assertThat(underV1.payRuleVersion()).isEqualTo("ledger.pay-book/" + this.key + "/1");
		assertThat(underV1.payBook().contentHash()).isEqualTo(v1.content().hash());
		assertThat(underV1.total()).isEqualTo(Money.of("160.00", "ETB"));
		assertThat(underV1.preview()).isFalse();
		assertThat(underV2.payRuleVersion()).isEqualTo("ledger.pay-book/" + this.key + "/2");
		assertThat(underV2.total()).isEqualTo(Money.of("180.00", "ETB"));
		assertThat(underV1.sourceKey()).isEqualTo(
				"assignment:" + underV1.assignmentId() + ":occurrence:" + underV1.occurrenceId() + ":pay");
	}

	// --- Done when: a customer discount never changes provider pay ---

	@Test
	void theSameAssignmentIsPaidTheSameWithAndWithoutACustomerDiscount() {
		ConfigVersion hourly = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		PayFacts facts = visit(Duration.ofHours(2));
		Money listPrice = Money.of("1250.00", "ETB");
		Money afterPromotion = Money.of("1062.50", "ETB");

		// Even a caller that passed what the customer pays after a 15 % promotion would not change
		// the pay of a pay book without a commission: no other rule type reads that amount.
		PayResult withoutDiscount = inEthiopia(() -> this.payRules.evaluate(hourly.ref(), facts));
		PayResult listed = inEthiopia(
				() -> this.payRules.evaluate(hourly.ref(), facts.withCommissionableAmount(listPrice)));
		PayResult discounted = inEthiopia(
				() -> this.payRules.evaluate(hourly.ref(), facts.withCommissionableAmount(afterPromotion)));

		assertThat(listed).isEqualTo(withoutDiscount);
		assertThat(discounted).isEqualTo(withoutDiscount);
		assertThat(withoutDiscount.total()).isEqualTo(Money.of("160.00", "ETB"));
	}

	// --- Maker-checker ---

	@Test
	void aPayBookCannotBePublishedWithoutASecondStaffMember() {
		assertThat(this.payBookType.publishApproval()).isEqualTo(ConfigType.PublishApproval.REQUIRED);
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(this.payBookType, this.key,
				IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), "illustrative", MAKER));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(this.payBookType, draft.id(), null, MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approval-not-required"));
		inEthiopia(() -> this.versions.submitForApproval(this.payBookType, draft.id(), null, MAKER));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(this.payBookType, draft.id(), MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
	}

	@Test
	void aDraftIsNeverEvaluatedForPayButCanBePreviewed() {
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(this.payBookType, this.key,
				IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), "illustrative", MAKER));

		assertThatExceptionOfType(PayBookVersionNotUsableException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(draft.ref(), visit(Duration.ofHours(2)))))
			.withMessageContaining("DRAFT");
		PayResult preview = inEthiopia(() -> this.payRules.preview(draft.id(), visit(Duration.ofHours(2))));
		assertThat(preview.preview()).isTrue();
		assertThat(preview.total()).isEqualTo(Money.of("160.00", "ETB"));
		assertThatIllegalStateException().isThrownBy(preview::sourceKey);
		assertThat(inEthiopia(() -> this.payRules.activeAt(this.key, this.clock.instant()))).isEmpty();
	}

	@Test
	void aPayBookThatDoesNotFitItsCurrencyIsRefusedBeforeItIsSaved() {
		String halfCent = IllustrativePayBooks.ETB_HOURLY.replace("\"40.00\"", "\"40.005\"");

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(halfCent), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems())
				.containsExactly("/rules/3/amount: has more decimal places than ETB allows"));
		assertThat(inEthiopia(() -> this.versions.history(this.payBookType, this.key))).isEmpty();
	}

	@Test
	void aPayBookInAnotherCurrencyThanTheMarketsIsRefusedBeforeItIsSaved() {
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(IllustrativePayBooks.UGX_HOURLY), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems())
				.containsExactly("/currency: must be ETB, the currency of the market"));
	}

	// --- Which versions can pay ---

	@Test
	void aVersionArchivedAfterItWasSupersededStillPaysTheWorkThatStoredIt() {
		ConfigVersion v1 = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		this.clock.advance(Duration.ofMinutes(1));
		publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY.replace("\"60.00\"", "\"70.00\""));
		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion archived = inEthiopia(
				() -> this.versions.archive(this.payBookType, v1.id(), CHECKER.because("Superseded")));
		assertThat(archived.status()).isEqualTo(Status.ARCHIVED);

		assertThat(inEthiopia(() -> this.payRules.evaluate(v1.ref(), visit(Duration.ofHours(2)))).total())
			.isEqualTo(Money.of("160.00", "ETB"));
	}

	@Test
	void aScheduledVersionReplacedForTheSameEffectiveTimeCannotPay() {
		Instant effective = NOW.plus(Duration.ofDays(30));
		ConfigVersion v1 = schedule(IllustrativePayBooks.ETB_HOURLY, effective);
		PayBookVersion offered = inEthiopia(() -> this.payRules.activeAt(this.key, effective)).orElseThrow();
		assertThat(offered.ref()).isEqualTo(v1.ref());

		// P0.20 lets a correction be published for the same effective time; the higher number wins.
		ConfigVersion v2 = schedule(IllustrativePayBooks.ETB_HOURLY.replace("\"60.00\"", "\"70.00\""), effective);
		assertThat(v1.effectiveFrom()).isEqualTo(v2.effectiveFrom());
		assertThat(inEthiopia(() -> this.payRules.activeAt(this.key, effective)).orElseThrow().ref())
			.isEqualTo(v2.ref());

		assertThatExceptionOfType(PayBookVersionNotUsableException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(offered, visit(Duration.ofHours(2)))))
			.withMessageContaining("never in force");
		assertThat(inEthiopia(() -> this.payRules.evaluate(v2.ref(), visit(Duration.ofHours(2)))).total())
			.isEqualTo(Money.of("180.00", "ETB"));
	}

	@Test
	void aVersionArchivedExactlyAtItsEffectiveTimeCannotPay() {
		Instant effective = NOW.plus(Duration.ofDays(30));
		ConfigVersion v1 = schedule(IllustrativePayBooks.ETB_HOURLY, effective);
		schedule(IllustrativePayBooks.ETB_HOURLY.replace("\"60.00\"", "\"70.00\""), effective);

		// At its effective time version 1 is not the active one (version 2 is), so P0.20 lets it be
		// archived then: closed at the very instant it would have taken effect, it never was in force.
		this.clock.fixAt(effective);
		ConfigVersion archived = inEthiopia(
				() -> this.versions.archive(this.payBookType, v1.id(), CHECKER.because("Replaced")));
		assertThat(archived.closedAt()).isEqualTo(archived.effectiveFrom());

		assertNotUsable(v1.ref(), "never in force");
	}

	@Test
	void aScheduledVersionCancelledBeforeItTookEffectCannotPay() {
		ConfigVersion scheduled = inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), "illustrative", MAKER);
			this.versions.submitForApproval(this.payBookType, draft.id(), NOW.plus(Duration.ofDays(30)), MAKER);
			return this.versions.approve(this.payBookType, draft.id(), CHECKER);
		});
		PayBookVersion offered = inEthiopia(() -> this.payRules.activeAt(this.key, NOW.plus(Duration.ofDays(31))))
			.orElseThrow();
		assertThat(offered.ref()).isEqualTo(scheduled.ref());
		inEthiopia(() -> this.versions.archive(this.payBookType, scheduled.id(), CHECKER.because("Wrong rate")));

		assertThatExceptionOfType(PayBookVersionNotUsableException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(offered, visit(Duration.ofHours(2)))))
			.withMessageContaining("never in force");
	}

	@Test
	void versionsAwaitingApprovalRejectedOrDiscardedCannotPay() {
		ConfigVersion pending = inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), null, MAKER);
			return this.versions.submitForApproval(this.payBookType, draft.id(), null, MAKER);
		});
		assertNotUsable(pending.ref(), "PENDING_APPROVAL");
		ConfigVersion rejected = inEthiopia(
				() -> this.versions.reject(this.payBookType, pending.id(), CHECKER.because("Wrong rate")));
		assertNotUsable(rejected.ref(), "REJECTED");
		ConfigVersion discarded = inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(IllustrativePayBooks.ETB_HOURLY), null, MAKER);
			return this.versions.discard(this.payBookType, draft.id(), MAKER);
		});
		assertNotUsable(discarded.ref(), "DISCARDED");
	}

	@Test
	void theStoredContentHashIsChecked() {
		ConfigVersion published = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		PayBookVersion stored = inEthiopia(() -> this.payRules.activeAt(this.key, this.clock.instant())).orElseThrow();
		PayBookVersion tampered = new PayBookVersion(published.ref(), "f".repeat(64));

		assertThat(inEthiopia(() -> this.payRules.evaluate(stored, visit(Duration.ofHours(2)))).total())
			.isEqualTo(Money.of("160.00", "ETB"));
		assertThatExceptionOfType(InvalidPayBookException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(tampered, visit(Duration.ofHours(2)))))
			.withMessageContaining("content hash");
	}

	@Test
	void aVersionOfAnotherTypeIsNotFoundAndAnotherMarketDoesNotSeeIt() {
		publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		ConfigVersionRef asPolicy = new ConfigVersionRef("scheduling.cancellation-policy", this.key, 1);

		assertThatExceptionOfType(ConfigVersionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(asPolicy, visit(Duration.ofHours(2)))));
		assertThat(inUganda(() -> this.payRules.activeAt(this.key, this.clock.instant()))).isEmpty();
	}

	// --- A market that is not active (fail closed) ---

	@Test
	void aMarketThatIsNotActiveSavesNoPayBookAndPaysNobody() {
		ConfigVersion published = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		PayBookVersion stored = inEthiopia(() -> this.payRules.activeAt(this.key, this.clock.instant())).orElseThrow();

		// Uganda is seeded inactive: its currency is not published, so it cannot be confirmed.
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inUganda(() -> this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(IllustrativePayBooks.UGX_HOURLY), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems())
				.containsExactly("/currency: market currency not available (market not active)"));
		assertThatExceptionOfType(MarketCurrencyUnavailableException.class)
			.isThrownBy(() -> inUganda(() -> this.payRules.evaluate(stored, visit(Duration.ofHours(2)))));
		assertThatExceptionOfType(MarketCurrencyUnavailableException.class)
			.isThrownBy(() -> inUganda(() -> this.payRules.evaluate(published.ref(), visit(Duration.ofHours(2)))));
		assertThatExceptionOfType(MarketCurrencyUnavailableException.class)
			.isThrownBy(() -> inUganda(() -> this.payRules.preview(published.id(), visit(Duration.ofHours(2)))));
	}

	// --- Holidays and currencies ---

	@Test
	void aPublicHolidayIsTheMarketsInTheServiceLocationsZone() {
		ConfigVersion published = publish(ETHIOPIA, IllustrativePayBooks.ETB_HOURLY);
		// International Labour Day, 1 May, is a seeded Ethiopian public holiday. 00:30 on 1 May in
		// Addis Ababa is still 30 April in UTC.
		Instant labourDay = Instant.parse("2031-04-30T21:30:00Z");
		Instant dayBefore = Instant.parse("2031-04-30T20:30:00Z");

		PayResult holiday = inEthiopia(() -> this.payRules.evaluate(published.ref(), at(labourDay, Duration.ofHours(2))));
		PayResult ordinary = inEthiopia(() -> this.payRules.evaluate(published.ref(), at(dayBefore, Duration.ofHours(2))));

		assertThat(holiday.holiday()).isTrue();
		assertThat(holiday.workDate()).isEqualTo(java.time.LocalDate.of(2031, 5, 1));
		assertThat(holiday.lines()).extracting(PayLine::ruleId)
			.containsExactly("standard-hourly", "public-holiday", "transport");
		assertThat(holiday.total()).isEqualTo(Money.of("220.00", "ETB"));
		assertThat(ordinary.holiday()).isFalse();
		assertThat(ordinary.total()).isEqualTo(Money.of("160.00", "ETB"));
	}

	private void assertNotUsable(ConfigVersionRef ref, String status) {
		assertThatExceptionOfType(PayBookVersionNotUsableException.class)
			.isThrownBy(() -> inEthiopia(() -> this.payRules.evaluate(ref, visit(Duration.ofHours(2)))))
			.withMessageContaining(status);
	}

	/** Creates, submits and approves an Ethiopian version of the test's key, to take effect at {@code effective}. */
	private ConfigVersion schedule(String json, Instant effective) {
		return inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(json), "illustrative values", MAKER);
			this.versions.submitForApproval(this.payBookType, draft.id(), effective, MAKER);
			return this.versions.approve(this.payBookType, draft.id(), CHECKER);
		});
	}

	/** Creates, submits and approves a version of the test's key: it takes effect now. */
	private ConfigVersion publish(UUID market, String json) {
		return MarketScope.call(market, () -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, this.key,
					IllustrativePayBooks.content(json), "illustrative values", MAKER);
			this.versions.submitForApproval(this.payBookType, draft.id(), null, MAKER);
			ConfigVersion approved = this.versions.approve(this.payBookType, draft.id(), CHECKER);
			assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
			return approved;
		});
	}

	private static PayFacts visit(Duration worked) {
		return at(VISIT, worked);
	}

	private static PayFacts at(Instant start, Duration worked) {
		return PayFacts.of(UuidV7.next(), UuidV7.next(), "cleaning.standard", "cleaner", null, start, start.plus(worked),
				ADDIS_ABABA, PayOutcome.COMPLETED);
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	private static <T> T inUganda(Supplier<T> operation) {
		return MarketScope.call(UGANDA, operation);
	}

}
