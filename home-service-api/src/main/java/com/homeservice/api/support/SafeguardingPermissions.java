package com.homeservice.api.support;

import com.homeservice.api.identity.Permission;

/**
 * The safeguarding permissions (support.yaml, "One audience", Q1). A manage permission never
 * implies a view permission.
 * <p>
 * OPEN-QUESTION (P1.S0-C, Q1; https://github.com/zekariass/home-service/pull/95): who the
 * safeguarding officer is, and which roles hold these permissions, is for the owner. The officer is
 * whoever holds {@link #APPROVE} in the market, a permission of its own that no ordinary
 * operations role holds. No role is seeded with it, so until the owner appoints an officer nothing
 * is approved and no enhanced-tier provider is cleared (fail closed).
 */
public final class SafeguardingPermissions {

	/** The requirements, clearances, meet-and-greets, first-visit reviews and the queue, without staff notes. */
	public static final Permission VIEW = Permission.of("support.view-safeguarding");

	/** The staff notes of those records; each read is logged in the access log. */
	public static final Permission VIEW_NOTES = Permission.of("support.view-safeguarding-notes");

	/** Schedule, reschedule and cancel meet-and-greets, and record their outcome. */
	public static final Permission MANAGE_MEET_AND_GREETS = Permission.of("support.manage-meet-and-greets");

	/** Record the finding of a first-visit review: the supervisor's visit or check-in call. */
	public static final Permission RECORD_FIRST_VISIT_REVIEWS = Permission.of("support.record-first-visit-reviews");

	/**
	 * The safeguarding officer's decisions: approve, reject or revoke a meet-and-greet, and approve,
	 * return or escalate a first-visit review.
	 */
	public static final Permission APPROVE = Permission.of("support.approve-safeguarding");

	/** The access log of sensitive household details (Q12). */
	public static final Permission VIEW_ACCESS_LOG = Permission.of("support.view-access-log");

	/** The provider module's permission for vetting details (provider Q25). */
	public static final Permission VIEW_VETTING_DETAILS = Permission.of("provider.view-vetting-details");

	private SafeguardingPermissions() {
	}

}
