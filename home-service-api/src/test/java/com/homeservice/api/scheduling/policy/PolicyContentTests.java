package com.homeservice.api.scheduling.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.homeservice.api.administration.versioning.ConfigContent;

/**
 * Validation of policy content: what the config types' validators refuse before a draft is saved,
 * so that every publishable version can be evaluated.
 */
class PolicyContentTests {

	@ParameterizedTest
	@EnumSource(PolicyKind.class)
	void theIllustrativePoliciesAreValid(PolicyKind kind) {
		assertThat(problems(kind, illustrative(kind))).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(PolicyKind.class)
	void anEmptyObjectReportsEveryMissingProperty(PolicyKind kind) {
		assertThat(problems(kind, "{}")).isNotEmpty().allSatisfy(problem -> assertThat(problem).endsWith("is required"));
	}

	@Test
	void unknownPropertiesAreRefusedSoATypoCannotPassSilently() {
		String json = IllustrativePolicies.CANCELLATION_JSON.replace("\"providerCompensated\": true",
				"\"providerCompensated\": true, \"providerCompensate\": true");

		assertThat(problems(PolicyKind.CANCELLATION, json))
			.containsExactly("/tiers/1/providerCompensate: is not a known property here");
	}

	@Test
	void tiersMustGoFromTheLongestNoticeToTheShortest() {
		String json = IllustrativePolicies.CANCELLATION_JSON.replace("PT24H", "PT0S")
			.replace("\"minNotice\": \"PT0S\", \"charge\": {\"type\": \"PERCENTAGE", "\"minNotice\": \"PT2H\", \"charge\": {\"type\": \"PERCENTAGE");

		assertThat(problems(PolicyKind.CANCELLATION, json)).contains("/tiers/1/minNotice: tiers must be ordered "
				+ "from the longest notice to the shortest, each shorter than the one before");
	}

	@Test
	void theLastTierMustCoverEveryNotice() {
		String json = IllustrativePolicies.CANCELLATION_JSON.replace("\"minNotice\": \"PT0S\"",
				"\"minNotice\": \"PT2H\"");

		assertThat(problems(PolicyKind.CANCELLATION, json))
			.containsExactly("/tiers/1/minNotice: the last tier must have a minNotice of PT0S, so that every notice is covered");
	}

	@Test
	void aPolicyNeedsAtLeastOneTier() {
		String json = """
				{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"}, "tiers": [],
				 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
				""";

		assertThat(problems(PolicyKind.CANCELLATION, json)).containsExactly("/tiers: must be a list of at least one tier");
	}

	@Test
	void valuesAreChecked() {
		String json = """
				{"currency": "etb", "rounding": {"mode": "UNNECESSARY", "increment": "0"},
				 "tiers": [
				   {"minNotice": "24 hours", "charge": {"type": "FREE"}, "providerCompensated": "no"},
				   {"minNotice": "-PT1H", "charge": {"type": "PERCENTAGE_OF_PRICE", "percent": "101"},
				    "providerCompensated": true},
				   {"minNotice": "PT0S", "charge": {"type": "FIXED", "amount": 200}, "providerCompensated": true}],
				 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": true}}
				""";

		assertThat(problems(PolicyKind.CANCELLATION, json)).containsExactlyInAnyOrder(
				"/currency: must be an ISO 4217 code of three upper-case letters, for example ETB",
				"/rounding/mode: must be one of [CEILING, DOWN, FLOOR, HALF_DOWN, HALF_EVEN, HALF_UP, UP]",
				"/rounding/increment: must be greater than zero",
				"/tiers/0/minNotice: must be an ISO-8601 duration, for example PT24H or PT30M",
				"/tiers/0/providerCompensated: must be true or false",
				"/tiers/1/minNotice: must not be negative",
				"/tiers/1/charge/percent: must be from 0 to 100",
				"/tiers/2/charge/amount: must be a decimal string of 0 or more, for example \"200.00\"",
				"/afterStart/providerCompensated: must be false when the charge is NOT_ALLOWED");
	}

	@Test
	void chargesHaveAFixedSetOfTypesEachWithItsOwnProperties() {
		String json = IllustrativePolicies.CANCELLATION_JSON
			.replace("{\"type\": \"FREE\"}", "{\"type\": \"FORMULA\", \"expression\": \"price * 0.5\"}")
			.replace("\"percent\": \"50\"", "\"percent\": \"50\", \"amount\": \"10.00\"");

		assertThat(problems(PolicyKind.CANCELLATION, json)).containsExactlyInAnyOrder(
				"/tiers/0/charge/type: must be one of [FIXED, FREE, NOT_ALLOWED, PERCENTAGE_OF_PRICE]",
				"/tiers/0/charge/expression: is not a known property here",
				"/tiers/1/charge/amount: is not a known property here");
	}

	@Test
	void amountsHaveAtMostFourDecimalPlacesAndArePlainDecimals() {
		assertThat(problems(PolicyKind.RESCHEDULING, IllustrativePolicies.RESCHEDULING_JSON.replace("150.00", "150.00001")))
			.containsExactly("/tiers/1/charge/amount: must have at most 4 decimal places");
		assertThat(problems(PolicyKind.RESCHEDULING, IllustrativePolicies.RESCHEDULING_JSON.replace("150.00", "1.5E+2")))
			.containsExactly("/tiers/1/charge/amount: must be a decimal string of 0 or more, for example \"200.00\"");
	}

	@Test
	void aRefundPolicyNeedsARuleForEveryCaseAndNoOther() {
		String json = IllustrativePolicies.REFUND_JSON.replace("\"NO_PROVIDER_ASSIGNED\"", "\"PROVIDER_LATE\"");

		assertThat(problems(PolicyKind.REFUND, json)).containsExactlyInAnyOrder("/cases/NO_PROVIDER_ASSIGNED: is required",
				"/cases/PROVIDER_LATE: is not a known property here");
	}

	@Test
	void aPercentageRefundNeedsItsPercentage() {
		String json = IllustrativePolicies.REFUND_JSON.replace("{\"rule\": \"FULL\"}", "{\"rule\": \"PERCENTAGE_OF_PAID\"}");

		assertThat(problems(PolicyKind.REFUND, json)).containsExactly("/cases/NO_PROVIDER_ASSIGNED/percent: is required");
	}

	@Test
	void anOvertimeStepMustBeLongerThanZero() {
		assertThat(problems(PolicyKind.OVERTIME, "{\"step\": \"PT0S\", \"maximumPerOccurrence\": \"PT2H\"}"))
			.containsExactly("/step: must be longer than zero");
	}

	@Test
	void aTrialIsAWholeNumberOfDays() {
		assertThat(problems(PolicyKind.REPLACEMENT, IllustrativePolicies.REPLACEMENT_JSON.replace("14", "14.5")))
			.containsExactly("/trialDays: must be a whole number, 0 or more");
		assertThat(problems(PolicyKind.REPLACEMENT, IllustrativePolicies.REPLACEMENT_JSON.replace("14", "-1")))
			.containsExactly("/trialDays: must be a whole number, 0 or more");
	}

	@Test
	void readingInvalidContentThrowsWithEveryProblem() {
		assertThatExceptionOfType(InvalidPolicyException.class)
			.isThrownBy(() -> PolicyContent.overtime(ConfigContent.parse("{\"step\": \"PT0S\"}"), "test/key/1"))
			.satisfies(ex -> {
				assertThat(ex.problems()).containsExactlyInAnyOrder("/maximumPerOccurrence: is required",
						"/step: must be longer than zero");
				assertThat(ex.getMessage()).startsWith("Policy test/key/1 cannot be evaluated");
			});
	}

	static String illustrative(PolicyKind kind) {
		return switch (kind) {
			case CANCELLATION -> IllustrativePolicies.CANCELLATION_JSON;
			case RESCHEDULING -> IllustrativePolicies.RESCHEDULING_JSON;
			case REFUND -> IllustrativePolicies.REFUND_JSON;
			case OVERTIME -> IllustrativePolicies.OVERTIME_JSON;
			case REPLACEMENT -> IllustrativePolicies.REPLACEMENT_JSON;
		};
	}

	private static List<String> problems(PolicyKind kind, String json) {
		return PolicyContent.problems(kind, ConfigContent.parse(json));
	}

}
