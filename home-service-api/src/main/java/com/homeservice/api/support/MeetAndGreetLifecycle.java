package com.homeservice.api.support;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The meet-and-greet status domain (support.yaml, "Status domains"; Design §4.2 step 3, §12.4).
 * Staff schedule it (SCHEDULED), move it, record its outcome or cancel it; the safeguarding officer
 * approves or rejects a SUITABLE outcome, never the staff member who recorded it and never the one
 * who conducted it (Q6(a)), and may later revoke an approval. NOT_SUITABLE, REJECTED, CANCELLED,
 * REVOKED and EXPIRED are final; a new meet-and-greet is a new record.
 * <p>
 * The system's rows (the cancellation when the request or agreement ends, and the expiry with
 * {@code reverifyAfterMonths}) come with the follow-up that adds their listener and timer (P1.S1-2);
 * a lapse by date needs neither, since the clearance is computed from stored data.
 */
public final class MeetAndGreetLifecycle {

	/** The record type of meet-and-greets in the status history and the access log. */
	public static final String RECORD_TYPE = "support.meet-and-greet";

	/** The event of a meet-and-greet's first history entry. */
	public static final String SCHEDULED_EVENT = "SCHEDULE";

	public enum Event {

		RESCHEDULE, RECORD_SUITABLE, RECORD_NOT_SUITABLE, CANCEL, APPROVE, REJECT, REVOKE

	}

	/**
	 * @param deciderApart the staff member deciding neither recorded the outcome nor conducted the
	 * meet-and-greet (Q6(a))
	 */
	public record Context(boolean deciderApart) {

	}

	/** Q6(a): the officer who decides is never the recorder and never the one who conducted it. */
	public static final Guard<Context> DECIDER_APART = Guard.of("decider-not-recorder-or-conductor",
			Context::deciderApart);

	/** The provider's clearance may have changed (support.yaml SafeguardingClearanceChanged, P1.S1-2). */
	public static final SideEffect CLEARANCE_CHANGED = SideEffect.named("clearance-changed");

	public static final TransitionTable<MeetAndGreetStatus, Event, Context> TABLE = TransitionTable
		.builder("support-meet-and-greet", MeetAndGreetStatus.class, Event.class, Context.class)
		.transition(MeetAndGreetStatus.SCHEDULED, Event.RESCHEDULE, MeetAndGreetStatus.SCHEDULED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(MeetAndGreetStatus.SCHEDULED, Event.RECORD_SUITABLE, MeetAndGreetStatus.AWAITING_APPROVAL)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(MeetAndGreetStatus.SCHEDULED, Event.RECORD_NOT_SUITABLE, MeetAndGreetStatus.NOT_SUITABLE)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(MeetAndGreetStatus.SCHEDULED, Event.CANCEL, MeetAndGreetStatus.CANCELLED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(MeetAndGreetStatus.AWAITING_APPROVAL, Event.APPROVE, MeetAndGreetStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.sideEffects(CLEARANCE_CHANGED)
		.add()
		.transition(MeetAndGreetStatus.AWAITING_APPROVAL, Event.REJECT, MeetAndGreetStatus.REJECTED)
		.allowedActors(ActorType.STAFF)
		.guard(DECIDER_APART)
		.add()
		.transition(MeetAndGreetStatus.APPROVED, Event.REVOKE, MeetAndGreetStatus.REVOKED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(CLEARANCE_CHANGED)
		.add()
		.build();

	private MeetAndGreetLifecycle() {
	}

}
