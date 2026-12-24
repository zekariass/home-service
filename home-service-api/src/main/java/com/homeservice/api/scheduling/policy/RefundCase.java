package com.homeservice.api.scheduling.policy;

/**
 * Why money is refunded, each with its own rule in a {@link PolicyKind#REFUND} policy. A fixed
 * set: a new case is added by engineering, with a new schema version. Partial refunds decided in
 * a dispute are finance's manual workflow (Design §10.7), not a policy case.
 */
public enum RefundCase {

	/** The customer cancelled an occurrence they had paid for (Design §10.7). */
	CUSTOMER_CANCELLATION,

	/** Nobody could be assigned after the customer paid (Design §5.3). */
	NO_PROVIDER_ASSIGNED,

	/** A placement had a gap in cover before a replacement started (Design §4.2). */
	PLACEMENT_COVER_GAP

}
