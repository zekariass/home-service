package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.ETB;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.Money;

/** The replacement rules, as pure functions, with the illustrative policy (a 14-day trial). */
class ReplacementPolicyTests {

	static final PolicyVersion VERSION = new PolicyVersion(
			new ConfigVersionRef(PolicyKind.REPLACEMENT.typeName(), "household.live-out", 1), "illustrative-hash");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** 08:00 in Addis Ababa. */
	static final Instant PLACEMENT_START = Instant.parse("2030-03-04T05:00:00Z");

	static final Money MONTHLY_FEE = Money.of("12000.00", "ETB");

	@Test
	void aReplacementWithinTheTrialIsFree() {
		ReplacementQuote quote = request(PLACEMENT_START.plus(Duration.ofDays(14)).minusNanos(1));

		assertThat(quote.withinTrial()).isTrue();
		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(quote.fee()).isEqualTo(Money.zero("ETB"));
		assertThat(quote.trialEndsAt()).isEqualTo(Instant.parse("2030-03-18T05:00:00Z"));
	}

	@Test
	void theTrialEndsAtTheSameLocalTimeAndARequestThenIsAfterIt() {
		ReplacementQuote quote = request(Instant.parse("2030-03-18T05:00:00Z"));

		assertThat(quote.withinTrial()).isFalse();
		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(quote.fee().amount().toPlainString()).isEqualTo("1200.00");
		assertThat(quote.policy()).isEqualTo(VERSION);
	}

	@Test
	void theTrialCountsCalendarDaysInTheServiceLocationsZone() {
		// Across the end of daylight saving time in New York (2030-11-03), 14 calendar days are 337 hours.
		ZoneId newYork = ZoneId.of("America/New_York");
		Instant start = Instant.parse("2030-10-28T12:00:00Z");

		ReplacementQuote quote = IllustrativePolicies.replacement()
			.evaluateCustomerRequest(VERSION, start, newYork, start, MONTHLY_FEE, ETB);

		assertThat(Duration.between(start, quote.trialEndsAt())).isEqualTo(Duration.ofHours(14 * 24 + 1));
	}

	@Test
	void theReplacementDeadlineIsTheConfiguredTimeAfterCoverEnded() {
		Instant coverEnded = Instant.parse("2030-04-01T12:00:00Z");

		ReplacementDeadline deadline = IllustrativePolicies.replacement().deadline(VERSION, coverEnded);

		assertThat(deadline.deadline()).isEqualTo(Instant.parse("2030-04-04T12:00:00Z"));
		assertThat(deadline.policy()).isEqualTo(VERSION);
	}

	private static ReplacementQuote request(Instant now) {
		return IllustrativePolicies.replacement()
			.evaluateCustomerRequest(VERSION, PLACEMENT_START, ADDIS_ABABA, now, MONTHLY_FEE, ETB);
	}

}
