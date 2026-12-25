package com.homeservice.api.provider;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The leave request status domain (provider.yaml, "Leave request", Q13). Created REQUESTED by the
 * provider or by staff recording the provider's request. The days are compared with today in the
 * provider's time zone. Staff may still cancel APPROVED leave that has begun, until its last day
 * has passed: that is its own event, {@link Event#CANCEL_STARTED}, so each (state, event) pair has
 * one row. The service picks the event and checks the guards first; every side effect is run by
 * {@code LeaveTransitions} from the result.
 * OPEN-QUESTION (P1.B0-C, Q13; https://github.com/zekariass/home-service/pull/44): the leave rules
 * depend on the employment model (decision D1). Placeholder, the contract's: whole days, no types
 * or entitlements, staff approval, the provider may cancel before it starts, and neither approving
 * nor cancelling releases or restores committed work (assignment decides, P1.C1).
 */
public final class LeaveLifecycle {

	/** The record type of leave requests in the status history. */
	public static final String RECORD_TYPE = "provider.leave-request";

	public enum Event {

		APPROVE, DECLINE, CANCEL, CANCEL_STARTED

	}

	/**
	 * Leave is whole local days in the provider's time zone, so on {@code startsOn} it has started.
	 * @param startNotPassed {@code startsOn} is today or later: the leave can still be approved
	 * @param notStarted {@code startsOn} is after today: the leave has not started, and the provider
	 * (or the system) may still cancel it once approved
	 * @param notEnded {@code endsOn} is today or later
	 */
	public record Context(boolean startNotPassed, boolean notStarted, boolean notEnded) {

		/** A context in which every guard holds. */
		public static final Context READY = new Context(true, true, true);

	}

	public static final Guard<Context> START_NOT_PASSED = Guard.of("leave-start-not-passed", Context::startNotPassed);

	public static final Guard<Context> NOT_STARTED = Guard.of("leave-not-started", Context::notStarted);

	public static final Guard<Context> NOT_ENDED = Guard.of("leave-not-ended", Context::notEnded);

	/** Approved leave appearing or disappearing changes the calendar: publish {@link ProviderAvailabilityChanged}. */
	public static final SideEffect PUBLISH_AVAILABILITY_CHANGED = SideEffect.named("publish-availability-changed");

	/** The provider is notified of a decision: publish {@link ProviderLeaveRequestDecided}. */
	public static final SideEffect PUBLISH_DECIDED = SideEffect.named("publish-leave-decided");

	public static final TransitionTable<LeaveRequestStatus, Event, Context> TABLE = TransitionTable
		.builder("provider-leave-request", LeaveRequestStatus.class, Event.class, Context.class)
		.transition(LeaveRequestStatus.REQUESTED, Event.APPROVE, LeaveRequestStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(START_NOT_PASSED)
		.sideEffects(PUBLISH_AVAILABILITY_CHANGED, PUBLISH_DECIDED)
		.add()
		.transition(LeaveRequestStatus.REQUESTED, Event.DECLINE, LeaveRequestStatus.DECLINED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(PUBLISH_DECIDED)
		.add()
		.transition(LeaveRequestStatus.REQUESTED, Event.CANCEL, LeaveRequestStatus.CANCELLED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF, ActorType.SYSTEM)
		.add()
		.transition(LeaveRequestStatus.APPROVED, Event.CANCEL, LeaveRequestStatus.CANCELLED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF, ActorType.SYSTEM)
		.guard(NOT_STARTED)
		.sideEffects(PUBLISH_AVAILABILITY_CHANGED)
		.add()
		.transition(LeaveRequestStatus.APPROVED, Event.CANCEL_STARTED, LeaveRequestStatus.CANCELLED)
		.allowedActors(ActorType.STAFF)
		.guard(NOT_ENDED)
		.sideEffects(PUBLISH_AVAILABILITY_CHANGED)
		.add()
		.build();

	private LeaveLifecycle() {
	}

}
