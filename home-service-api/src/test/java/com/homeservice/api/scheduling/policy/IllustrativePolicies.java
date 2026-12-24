package com.homeservice.api.scheduling.policy;

import java.util.Optional;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.scheduling.policy.PolicyContent.CurrencyRules;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Policy content for tests. <b>Every value here is illustrative</b>, chosen to exercise the rules,
 * and none of it is a business decision (Design §5.2, AGENTS.md rule 3).
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O1; Plan §3
 * decision D7): the real cancellation, rescheduling, refund, overtime and replacement values for
 * the launch services. When D7 is decided they are published
 * as configuration through Admin or the Market Pack seed (P1.L6), never written into code.
 */
final class IllustrativePolicies {

	static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	/** ETB and UGX, as the markets module seeds them. */
	static final CurrencyDefinitions CURRENCIES = code -> switch (code) {
		case "ETB" -> Optional.of(ETB);
		case "UGX" -> Optional.of(UGX);
		default -> Optional.empty();
	};

	/** Currency checks with no current market. */
	static final CurrencyRules NO_MARKET = new CurrencyRules(CURRENCIES, Optional::empty);

	/** Currency checks in a market whose currency is ETB. */
	static final CurrencyRules IN_ETHIOPIA = new CurrencyRules(CURRENCIES, () -> Optional.of("ETB"));

	/** The config types, validating as in the Ethiopia market. */
	static final PolicyTypes TYPES = PolicyTypes.create(IN_ETHIOPIA);

	/**
	 * Illustrative cancellation policy, in the shape of Design §10.7's example: free up to 24
	 * hours before, then 50% of the price with the provider compensated, and not allowed once the
	 * visit has started.
	 */
	static final String CANCELLATION_JSON = """
			{"currency": "ETB",
			 "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "tiers": [
			   {"minNotice": "PT24H", "charge": {"type": "FREE"}, "providerCompensated": false},
			   {"minNotice": "PT0S", "charge": {"type": "PERCENTAGE_OF_PRICE", "percent": "50"},
			    "providerCompensated": true}],
			 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
			""";

	/** Illustrative rescheduling policy: free up to 6 hours before, then a fixed ETB 150.00 fee. */
	static final String RESCHEDULING_JSON = """
			{"currency": "ETB",
			 "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "tiers": [
			   {"minNotice": "PT6H", "charge": {"type": "FREE"}, "providerCompensated": false},
			   {"minNotice": "PT0S", "charge": {"type": "FIXED", "amount": "150.00"}, "providerCompensated": false}],
			 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
			""";

	/** Illustrative refund policy. */
	static final String REFUND_JSON = """
			{"currency": "ETB",
			 "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "cases": {
			   "CUSTOMER_CANCELLATION": {"rule": "PAID_MINUS_CHARGE"},
			   "NO_PROVIDER_ASSIGNED": {"rule": "FULL"},
			   "PLACEMENT_COVER_GAP": {"rule": "PRO_RATA"}}}
			""";

	/** Illustrative overtime policy: half-hour steps, at most 2 hours per occurrence. */
	static final String OVERTIME_JSON = """
			{"step": "PT30M", "maximumPerOccurrence": "PT2H"}
			""";

	/**
	 * Illustrative replacement policy: a 14-day trial (Design §4.2 says "for example 7 to 14
	 * days"), 3 days to replace, and 10% of the monthly fee after the trial.
	 */
	static final String REPLACEMENT_JSON = """
			{"currency": "ETB",
			 "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "trialDays": 14,
			 "replacementWithin": "P3D",
			 "afterTrial": {"type": "PERCENTAGE_OF_PRICE", "percent": "10"}}
			""";

	private IllustrativePolicies() {
	}

	static ConfigContent content(String json) {
		return ConfigContent.parse(json);
	}

	static NoticeChargePolicy cancellation() {
		return PolicyContent.noticeCharge(content(CANCELLATION_JSON), "illustrative cancellation");
	}

	static NoticeChargePolicy rescheduling() {
		return PolicyContent.noticeCharge(content(RESCHEDULING_JSON), "illustrative rescheduling");
	}

	static RefundPolicy refund() {
		return PolicyContent.refund(content(REFUND_JSON), "illustrative refund");
	}

	static OvertimePolicy overtime() {
		return PolicyContent.overtime(content(OVERTIME_JSON), "illustrative overtime");
	}

	static ReplacementPolicy replacement() {
		return PolicyContent.replacement(content(REPLACEMENT_JSON), "illustrative replacement");
	}

}
