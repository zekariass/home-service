package com.homeservice.api.scheduling.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.scheduling.policy.ExtensionDecision.Refusal;

/** The overtime rules, as pure functions, with the illustrative policy (steps of 30 minutes, 2 hours at most). */
class OvertimePolicyTests {

	static final PolicyVersion VERSION = new PolicyVersion(
			new ConfigVersionRef(PolicyKind.OVERTIME.typeName(), "cleaning.deep", 1), "illustrative-hash");

	static final Instant NOW = Instant.parse("2030-03-10T10:00:00Z");

	@Test
	void anExtensionInWholeStepsWithinTheMaximumIsAllowed() {
		ExtensionDecision decision = extend(Duration.ofMinutes(30), Duration.ofHours(1));

		assertThat(decision.allowed()).isTrue();
		assertThat(decision.refusal()).isNull();
		assertThat(decision.remaining()).isEqualTo(Duration.ofMinutes(90));
		assertThat(decision.policy()).isEqualTo(VERSION);
	}

	@Test
	void reachingTheMaximumExactlyIsAllowedAndOneStepMoreIsNot() {
		assertThat(extend(Duration.ofHours(1), Duration.ofHours(1)).allowed()).isTrue();
		assertThat(extend(Duration.ofHours(1), Duration.ofMinutes(90)).refusal()).isEqualTo(Refusal.EXCEEDS_MAXIMUM);
		assertThat(extend(Duration.ofHours(2), Duration.ofMinutes(30)).refusal()).isEqualTo(Refusal.EXCEEDS_MAXIMUM);
	}

	@Test
	void anExtensionMustBeAPositiveMultipleOfTheStep() {
		assertThat(extend(Duration.ZERO, Duration.ofMinutes(45)).refusal()).isEqualTo(Refusal.NOT_A_MULTIPLE_OF_STEP);
		assertThat(extend(Duration.ZERO, Duration.ZERO).refusal()).isEqualTo(Refusal.NOT_A_MULTIPLE_OF_STEP);
	}

	@Test
	void aZeroMaximumAllowsNoOvertime() {
		OvertimePolicy none = PolicyContent.overtime(
				IllustrativePolicies.content("{\"step\": \"PT30M\", \"maximumPerOccurrence\": \"PT0S\"}"), "test");

		assertThat(none.evaluate(VERSION, Duration.ZERO, Duration.ofMinutes(30), NOW).refusal())
			.isEqualTo(Refusal.EXCEEDS_MAXIMUM);
	}

	@Test
	void hugeInputsAreRefusedWithoutOverflow() {
		Duration centuries = Duration.ofDays(300L * 366);

		assertThat(extend(Duration.ZERO, centuries).refusal()).isEqualTo(Refusal.EXCEEDS_MAXIMUM);
		assertThat(extend(centuries, Duration.ofMinutes(30)).refusal()).isEqualTo(Refusal.EXCEEDS_MAXIMUM);
		assertThat(extend(Duration.ofSeconds(Long.MAX_VALUE), Duration.ofSeconds(Long.MAX_VALUE)).remaining())
			.isEqualTo(Duration.ZERO);
	}

	@Test
	void negativeDurationsAreRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> extend(Duration.ofMinutes(-30), Duration.ofMinutes(30)));
		assertThatIllegalArgumentException().isThrownBy(() -> extend(Duration.ZERO, Duration.ofMinutes(-30)));
	}

	private static ExtensionDecision extend(Duration alreadyApproved, Duration requested) {
		return IllustrativePolicies.overtime().evaluate(VERSION, alreadyApproved, requested, NOW);
	}

}
