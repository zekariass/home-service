package com.homeservice.api.scheduling.policy;

import java.util.EnumSet;
import java.util.Set;

/**
 * Why money is refunded, each with its own rule in a {@link PolicyKind#REFUND} policy. A fixed
 * set: a new case is added by engineering, with a new schema version. Partial refunds decided in
 * a dispute are finance's manual workflow (Design §10.7), not a policy case.
 * <p>
 * Each case allows only the rule types the design leaves open for it ({@link #allowedRules()});
 * the validator refuses any other.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O3): the design fixes the
 * outcome of two cases ({@link #NO_PROVIDER_ASSIGNED} and {@link #PLACEMENT_COVER_GAP}), so they
 * allow one rule each. The owner can widen them.
 */
public enum RefundCase {

	/**
	 * The customer cancelled an occurrence they had paid for (Design §10.7): any rule but
	 * {@code PRO_RATA}, which has no cover gap to work from.
	 */
	CUSTOMER_CANCELLATION(EnumSet.of(RefundRuleType.FULL, RefundRuleType.NONE, RefundRuleType.PERCENTAGE_OF_PAID,
			RefundRuleType.PAID_MINUS_CHARGE)),

	/**
	 * Nobody could be assigned after the customer paid: Design §5.3 calls for "an automatic
	 * refund", so only {@code FULL}.
	 */
	NO_PROVIDER_ASSIGNED(EnumSet.of(RefundRuleType.FULL)),

	/**
	 * A placement had a gap in cover before a replacement started: Design §4.2 step 7 gives "a
	 * pro-rata credit or refund for any gap in cover", so only {@code PRO_RATA}.
	 */
	PLACEMENT_COVER_GAP(EnumSet.of(RefundRuleType.PRO_RATA));

	private final Set<RefundRuleType> allowedRules;

	RefundCase(Set<RefundRuleType> allowedRules) {
		this.allowedRules = Set.copyOf(allowedRules);
	}

	/** The rule types a policy may configure for this case. */
	public Set<RefundRuleType> allowedRules() {
		return this.allowedRules;
	}

}
