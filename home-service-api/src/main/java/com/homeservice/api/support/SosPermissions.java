package com.homeservice.api.support;

import com.homeservice.api.identity.Permission;

/**
 * The SOS permissions (support.yaml PERMISSIONS). Identity keeps no catalogue of permission codes
 * and seeds no roles, so nothing is seeded: a role that grants these codes makes its holders SOS
 * responders.
 * <p>
 * OPEN-QUESTION (P1.G0-C, Q11; https://github.com/zekariass/home-service/pull/129): which roles hold
 * them. Placeholder: nobody until identity's roles are seeded; the Market Pack item
 * SOS_RESPONDERS_ASSIGNED ({@link SosRespondersPackCheck}) keeps a market from going live until
 * someone holds both.
 */
public final class SosPermissions {

	/** SOS alerts with their location; every read of the coordinates is audited. */
	public static final Permission VIEW_ALERTS = Permission.of("support.view-sos-alerts");

	/** Acknowledge and resolve an SOS alert (with {@link #VIEW_ALERTS}). */
	public static final Permission RESPOND = Permission.of("support.respond-to-sos");

	/**
	 * Fulfilment's permission for the live board: its holders without {@link #VIEW_ALERTS} get the
	 * location-free "SOS active" list.
	 */
	public static final Permission VIEW_VISITS = Permission.of("fulfilment.view-visits");

	private SosPermissions() {
	}

}
