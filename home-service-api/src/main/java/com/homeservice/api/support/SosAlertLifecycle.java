package com.homeservice.api.support;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The SOS alert status domain (support.yaml PROVIDER SOS, STATES). A provider's raise creates an
 * alert OPEN; staff acknowledge it (they take it, so other staff see someone is on it) and resolve it
 * with an outcome. RESOLVED is final. THE OUTCOME IS REQUIRED, and there is no other way to dismiss,
 * hide or cancel an alert, not even for the provider: the table has no row any provider may take.
 * <p>
 * OPEN-QUESTION (P1.G0-C, Q9; https://github.com/zekariass/home-service/pull/129): who may resolve an
 * alert, and whether the provider may cancel a false alarm. Placeholder: any staff user with
 * {@link SosPermissions#RESPOND} in the market (checked by the web layer); the provider tells
 * operations, who resolve it as FALSE_ALARM.
 */
public final class SosAlertLifecycle {

	/** The record type of SOS alerts in the status history and the audit log. */
	public static final String RECORD_TYPE = "support.sos-alert";

	/** The event of an alert's first history entry. */
	public static final String RAISED_EVENT = "RAISE";

	public enum Event {

		ACKNOWLEDGE, RESOLVE

	}

	/** @param outcomeGiven the resolution names its outcome */
	public record Context(boolean outcomeGiven) {

	}

	/** An alert leaves the board only with a recorded outcome. */
	public static final Guard<Context> OUTCOME_GIVEN = Guard.of("outcome-given", Context::outcomeGiven);

	public static final TransitionTable<SosAlertStatus, Event, Context> TABLE = TransitionTable
		.builder("support-sos-alert", SosAlertStatus.class, Event.class, Context.class)
		.transition(SosAlertStatus.OPEN, Event.ACKNOWLEDGE, SosAlertStatus.ACKNOWLEDGED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(SosAlertStatus.OPEN, Event.RESOLVE, SosAlertStatus.RESOLVED)
		.allowedActors(ActorType.STAFF)
		.guard(OUTCOME_GIVEN)
		.add()
		.transition(SosAlertStatus.ACKNOWLEDGED, Event.RESOLVE, SosAlertStatus.RESOLVED)
		.allowedActors(ActorType.STAFF)
		.guard(OUTCOME_GIVEN)
		.add()
		.build();

	private SosAlertLifecycle() {
	}

}
