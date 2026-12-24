package com.homeservice.api.scheduling.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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
 * Policies as versioned configuration in the real application: the config types are registered
 * by the scheduling module, published through P0.20's maker-checker lifecycle, and evaluated by
 * {@link PolicyService} with the application's clock and the seeded currencies.
 * <p>
 * Config versions are kept for good (AGENTS.md section 6), so every test uses a fresh key and
 * nothing is deleted. The values are illustrative ({@link IllustrativePolicies}).
 */
@IntegrationTest
class PolicyServiceIntegrationTest {

	/** The seeded Ethiopia market (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-policy-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-policy-checker"), "admin-console");

	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	/** A visit a week later, at 09:00 in Addis Ababa. */
	static final Instant VISIT = Instant.parse("2030-03-08T06:00:00Z");

	static final Money PRICE = Money.of("1250.00", "ETB");

	@Autowired
	PolicyService policies;

	@Autowired
	ConfigVersions versions;

	/** The registered config types, which ConfigVersions requires. */
	@Autowired
	PolicyTypes types;

	@Autowired
	TestClock clock;

	String key;

	@BeforeEach
	void freshKeyAndFixedTime() {
		this.key = "test-" + UuidV7.next();
		this.clock.fixAt(START);
	}

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	// --- Done when: a cancellation 23 and 25 hours before a visit matches the configured rule ---

	@Test
	void cancellations23And25HoursBeforeAVisitMatchThePublishedPolicy() {
		ConfigVersion published = publish(this.types.of(PolicyKind.CANCELLATION), IllustrativePolicies.CANCELLATION_JSON);
		PolicyVersion inForce = inEthiopia(
				() -> this.policies.activeAt(PolicyKind.CANCELLATION, this.key, this.clock.instant()))
			.orElseThrow();
		assertThat(inForce).isEqualTo(new PolicyVersion(published.ref(), published.content().hash()));

		this.clock.fixAt(VISIT.minus(Duration.ofHours(23)));
		NoticeChargeQuote late = inEthiopia(() -> this.policies.cancellation(inForce.ref(), VISIT, PRICE));
		this.clock.fixAt(VISIT.minus(Duration.ofHours(25)));
		NoticeChargeQuote early = inEthiopia(() -> this.policies.cancellation(inForce.ref(), VISIT, PRICE));

		assertThat(late.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(late.fee()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(late.providerCompensated()).isTrue();
		assertThat(late.policy()).isEqualTo(inForce);
		assertThat(early.outcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(early.fee()).isEqualTo(Money.zero("ETB"));
		assertThat(early.policy()).isEqualTo(inForce);
	}

	// --- Versioning ---

	@Test
	void aStoredRefKeepsItsVersionAfterANewOneIsPublished() {
		ConfigVersion v1 = publish(this.types.of(PolicyKind.CANCELLATION), IllustrativePolicies.CANCELLATION_JSON);
		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion v2 = publish(this.types.of(PolicyKind.CANCELLATION),
				IllustrativePolicies.CANCELLATION_JSON.replace("PT24H", "PT48H"));

		assertThat(inEthiopia(() -> this.policies.activeAt(PolicyKind.CANCELLATION, this.key, this.clock.instant()))
			.map(PolicyVersion::ref)).contains(v2.ref());
		this.clock.fixAt(VISIT.minus(Duration.ofHours(30)));
		assertThat(inEthiopia(() -> this.policies.cancellation(v1.ref(), VISIT, PRICE)).outcome())
			.isEqualTo(ChargeOutcome.FREE);
		assertThat(inEthiopia(() -> this.policies.cancellation(v2.ref(), VISIT, PRICE)).outcome())
			.isEqualTo(ChargeOutcome.FEE);
	}

	@Test
	void aPolicyCannotBePublishedWithoutASecondStaffMember() {
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(this.types.of(PolicyKind.CANCELLATION), this.key,
				IllustrativePolicies.content(IllustrativePolicies.CANCELLATION_JSON), "illustrative", MAKER));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(
					() -> this.versions.publish(this.types.of(PolicyKind.CANCELLATION), draft.id(), null, MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approval-not-required"));
		inEthiopia(() -> this.versions.submitForApproval(this.types.of(PolicyKind.CANCELLATION), draft.id(), null, MAKER));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(this.types.of(PolicyKind.CANCELLATION), draft.id(), MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
	}

	@Test
	void aDraftInTheWrongFormatIsRefusedBeforeItIsSaved() {
		String withoutLastTier = IllustrativePolicies.CANCELLATION_JSON.replace("\"minNotice\": \"PT0S\"",
				"\"minNotice\": \"PT2H\"");

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.types.of(PolicyKind.CANCELLATION), this.key,
					IllustrativePolicies.content(withoutLastTier), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/tiers/1/minNotice: the last tier must have a minNotice of PT0S, so that every notice is covered"));
		assertThat(inEthiopia(() -> this.versions.history(this.types.of(PolicyKind.CANCELLATION), this.key))).isEmpty();
	}

	@Test
	void theRegisteredValidatorChecksTheCurrencyAgainstTheSeededCurrenciesAndTheMarket() {
		String inDollars = IllustrativePolicies.CANCELLATION_JSON.replace("ETB", "USD");
		String unknown = IllustrativePolicies.CANCELLATION_JSON.replace("ETB", "XYZ");
		String tooFine = IllustrativePolicies.CANCELLATION_JSON.replace("\"increment\": \"0.01\"",
				"\"increment\": \"0.001\"");

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.types.of(PolicyKind.CANCELLATION),
					this.key, IllustrativePolicies.content(inDollars), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/currency: must be the market's currency, ETB"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.types.of(PolicyKind.CANCELLATION),
					this.key, IllustrativePolicies.content(unknown), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/currency: is not a configured currency"));
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(this.types.of(PolicyKind.CANCELLATION),
					this.key, IllustrativePolicies.content(tooFine), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems())
				.containsExactly("/rounding/increment: is finer than the minor unit of ETB (2 decimal places)"));
	}

	@Test
	void aRefOfAnotherKindIsNotFound() {
		ConfigVersion rescheduling = publish(this.types.of(PolicyKind.RESCHEDULING), IllustrativePolicies.RESCHEDULING_JSON);
		ConfigVersionRef asCancellation = new ConfigVersionRef(PolicyKind.CANCELLATION.typeName(), this.key,
				rescheduling.number());

		assertThatExceptionOfType(ConfigVersionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.policies.cancellation(rescheduling.ref(), VISIT, PRICE)));
		assertThatExceptionOfType(ConfigVersionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.policies.cancellation(asCancellation, VISIT, PRICE)));
	}

	/** Creates, submits and approves a version of the test's key: it takes effect now. */
	private ConfigVersion publish(ConfigType type, String json) {
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(type, this.key,
				IllustrativePolicies.content(json), "illustrative values", MAKER));
		inEthiopia(() -> this.versions.submitForApproval(type, draft.id(), null, MAKER));
		ConfigVersion approved = inEthiopia(() -> this.versions.approve(type, draft.id(), CHECKER));
		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		return approved;
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
