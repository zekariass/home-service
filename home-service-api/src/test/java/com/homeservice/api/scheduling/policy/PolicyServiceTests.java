package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.TYPES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * {@link PolicyService} over an in-memory version store: it reads the version a ref names, uses
 * the injected clock and the configured currency, and records the version in every result.
 */
class PolicyServiceTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final String KEY = "cleaning.deep";

	static final Instant PUBLISHED_AT = Instant.parse("2030-02-01T00:00:00Z");

	/** A visit at 09:00 in Addis Ababa. */
	static final Instant VISIT = Instant.parse("2030-03-10T06:00:00Z");

	static final Money PRICE = Money.of("1250.00", "ETB");

	final InMemoryConfigVersions versions = new InMemoryConfigVersions();

	final TestClock clock = new TestClock();

	final CurrencyDefinitions currencies = code -> Optional.of(new CurrencyDefinition(code, code.equals("UGX") ? 0 : 2));

	final PolicyService service = new PolicyService(this.versions, IllustrativePolicies.TYPES, this.currencies, this.clock);

	ConfigVersion v1;

	@BeforeEach
	void publishTheIllustrativeCancellationPolicy() {
		this.v1 = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 1, Status.PUBLISHED, 1,
				IllustrativePolicies.CANCELLATION_JSON, PUBLISHED_AT);
	}

	// --- Done when: a cancellation 23 and 25 hours before a visit matches the configured rule ---

	@Test
	void cancelling23HoursBeforeAVisitCostsTheConfiguredFee() {
		this.clock.fixAt(VISIT.minus(Duration.ofHours(23)));

		NoticeChargeQuote quote = inEthiopia(() -> this.service.cancellation(this.v1.ref(), VISIT, PRICE));

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(quote.fee()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(quote.providerCompensated()).isTrue();
		assertThat(quote.evaluatedAt()).isEqualTo(VISIT.minus(Duration.ofHours(23)));
		assertThat(quote.policy()).isEqualTo(new PolicyVersion(this.v1.ref(), this.v1.content().hash()));
	}

	@Test
	void cancelling25HoursBeforeAVisitIsFree() {
		this.clock.fixAt(VISIT.minus(Duration.ofHours(25)));

		NoticeChargeQuote quote = inEthiopia(() -> this.service.cancellation(this.v1.ref(), VISIT, PRICE));

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(quote.fee()).isEqualTo(Money.zero("ETB"));
		assertThat(quote.providerCompensated()).isFalse();
		assertThat(quote.policy().ref()).isEqualTo(this.v1.ref());
	}

	// --- Versions ---

	@Test
	void aStoredRefKeepsItsVersionAfterALaterOneIsPublished() {
		ConfigVersion v2 = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 2, Status.PUBLISHED, 1,
				IllustrativePolicies.CANCELLATION_JSON.replace("PT24H", "PT48H"), PUBLISHED_AT.plus(Duration.ofDays(1)));
		this.clock.fixAt(VISIT.minus(Duration.ofHours(30)));

		assertThat(inEthiopia(() -> this.service.cancellation(this.v1.ref(), VISIT, PRICE)).outcome())
			.isEqualTo(ChargeOutcome.FREE);
		assertThat(inEthiopia(() -> this.service.cancellation(v2.ref(), VISIT, PRICE)).outcome())
			.isEqualTo(ChargeOutcome.FEE);
		assertThat(inEthiopia(() -> this.service.activeAt(PolicyKind.CANCELLATION, KEY, this.clock.instant())))
			.contains(new PolicyVersion(v2.ref(), v2.content().hash()));
		assertThat(inEthiopia(() -> this.service.activeAt(PolicyKind.CANCELLATION, KEY, PUBLISHED_AT)))
			.contains(new PolicyVersion(this.v1.ref(), this.v1.content().hash()));
	}

	@Test
	void aKeyWithoutAPolicyHasNoActiveVersion() {
		assertThat(inEthiopia(() -> this.service.activeAt(PolicyKind.CANCELLATION, "laundry.standard", VISIT)))
			.isEmpty();
		assertThat(inEthiopia(() -> this.service.activeAt(PolicyKind.RESCHEDULING, KEY, VISIT))).isEmpty();
	}

	@Test
	void anArchivedVersionCanStillBeEvaluated() {
		ConfigVersion archived = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), "cleaning.regular", 1,
				Status.ARCHIVED, 1, IllustrativePolicies.CANCELLATION_JSON, PUBLISHED_AT);
		this.clock.fixAt(VISIT.minus(Duration.ofHours(23)));

		assertThat(inEthiopia(() -> this.service.cancellation(archived.ref(), VISIT, PRICE)).outcome())
			.isEqualTo(ChargeOutcome.FEE);
	}

	@Test
	void aVersionThatWasNeverPublishedIsRefused() {
		ConfigVersion draft = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 3, Status.DRAFT, 1,
				IllustrativePolicies.CANCELLATION_JSON, null);
		ConfigVersion pending = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 4,
				Status.PENDING_APPROVAL, 1, IllustrativePolicies.CANCELLATION_JSON, null);

		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(draft.ref(), VISIT, PRICE)))
			.withMessageContaining("DRAFT");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(pending.ref(), VISIT, PRICE)));		ConfigVersion rejected = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 5,
				Status.REJECTED, 1, IllustrativePolicies.CANCELLATION_JSON, null);
		ConfigVersion discarded = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), KEY, 6,
				Status.DISCARDED, 1, IllustrativePolicies.CANCELLATION_JSON, null);
		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(rejected.ref(), VISIT, PRICE)))
			.withMessageContaining("REJECTED");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(discarded.ref(), VISIT, PRICE)))
			.withMessageContaining("DISCARDED");
	}

	@Test
	void aRefOfAnotherKindIsNotFound() {
		ConfigVersionRef asRescheduling = new ConfigVersionRef(PolicyKind.RESCHEDULING.typeName(), KEY, 1);

		assertThatExceptionOfType(ConfigVersionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(asRescheduling, VISIT, PRICE)));
	}

	@Test
	void anUnsupportedSchemaVersionIsRefused() {
		ConfigVersion future = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.CANCELLATION), "cleaning.future", 1,
				Status.PUBLISHED, 2, IllustrativePolicies.CANCELLATION_JSON, PUBLISHED_AT);

		assertThatExceptionOfType(InvalidPolicyException.class)
			.isThrownBy(() -> inEthiopia(() -> this.service.cancellation(future.ref(), VISIT, PRICE)));
	}

	// --- Market scope ---

	@Test
	void aMarketScopeIsRequired() {
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.service.cancellation(this.v1.ref(), VISIT, PRICE));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.service.activeAt(PolicyKind.CANCELLATION, KEY, VISIT));
	}

	@Test
	void anotherMarketsVersionIsNotFound() {
		assertThatExceptionOfType(ConfigVersionNotFoundException.class).isThrownBy(
				() -> MarketScope.call(UGANDA, () -> this.service.cancellation(this.v1.ref(), VISIT, PRICE)));
	}

	// --- The other kinds through the service ---

	@Test
	void reschedulingRefundOvertimeAndReplacementAreEvaluatedFromTheirVersions() {
		ConfigVersion rescheduling = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.RESCHEDULING), KEY, 1,
				Status.PUBLISHED, 1, IllustrativePolicies.RESCHEDULING_JSON, PUBLISHED_AT);
		ConfigVersion refund = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.REFUND), KEY, 1, Status.PUBLISHED, 1,
				IllustrativePolicies.REFUND_JSON, PUBLISHED_AT);
		ConfigVersion overtime = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.OVERTIME), KEY, 1, Status.PUBLISHED, 1,
				IllustrativePolicies.OVERTIME_JSON, PUBLISHED_AT);
		ConfigVersion replacement = this.versions.put(ETHIOPIA, TYPES.of(PolicyKind.REPLACEMENT), "household.live-out", 1,
				Status.PUBLISHED, 1, IllustrativePolicies.REPLACEMENT_JSON, PUBLISHED_AT);
		this.clock.fixAt(VISIT.minus(Duration.ofHours(5)));

		NoticeChargeQuote reschedule = inEthiopia(() -> this.service.rescheduling(rescheduling.ref(), VISIT, PRICE));
		assertThat(reschedule.fee()).isEqualTo(Money.of("150.00", "ETB"));
		assertThat(reschedule.policy().ref()).isEqualTo(rescheduling.ref());

		RefundQuote refunded = inEthiopia(() -> this.service.refund(refund.ref(), RefundCase.CUSTOMER_CANCELLATION,
				RefundBasis.ofPaid(PRICE).withCharge(Money.of("625.00", "ETB"))));
		assertThat(refunded.refund()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(refunded.policy().ref()).isEqualTo(refund.ref());

		ExtensionDecision extension = inEthiopia(
				() -> this.service.extension(overtime.ref(), Duration.ZERO, Duration.ofHours(1)));
		assertThat(extension.allowed()).isTrue();
		assertThat(extension.evaluatedAt()).isEqualTo(this.clock.instant());

		Instant placementStart = this.clock.instant().minus(Duration.ofDays(20));
		ReplacementQuote replaced = inEthiopia(() -> this.service.customerReplacement(replacement.ref(), placementStart,
				ZoneId.of("Africa/Addis_Ababa"), Money.of("12000.00", "ETB")));
		assertThat(replaced.withinTrial()).isFalse();
		assertThat(replaced.fee()).isEqualTo(Money.of("1200.00", "ETB"));

		ReplacementDeadline deadline = inEthiopia(
				() -> this.service.replacementDeadline(replacement.ref(), this.clock.instant()));
		assertThat(deadline.deadline()).isEqualTo(this.clock.instant().plus(Duration.ofDays(3)));
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
