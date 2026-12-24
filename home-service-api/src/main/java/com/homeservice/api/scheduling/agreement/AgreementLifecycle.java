package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.shared.statemachine.ActorType.CUSTOMER;
import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The agreement's transition table (Design §8.5): its statuses are about the agreement only.
 * <pre>
 * | From                         | Event           | Guard           | To            | Side effects                                       | Actors                 |
 * | AWAITING_PAYMENT             | CONFIRM_PAYMENT | not-a-placement | ACTIVE        |                                                    | STAFF, SYSTEM, GATEWAY |
 * | AWAITING_PAYMENT             | START_TRIAL     | is-placement    | TRIAL         |                                                    | STAFF, SYSTEM, GATEWAY |
 * | TRIAL                        | END_TRIAL       |                 | ACTIVE        |                                                    | STAFF, SYSTEM          |
 * | ACTIVE                       | PAUSE           |                 | PAUSED        |                                                    | STAFF, SYSTEM          |
 * | PAUSED                       | RESUME          |                 | ACTIVE        |                                                    | STAFF, SYSTEM          |
 * | ACTIVE                       | GIVE_NOTICE     | is-placement    | NOTICE_PERIOD |                                                    | CUSTOMER, STAFF        |
 * | ACTIVE, NOTICE_PERIOD        | COMPLETE        |                 | COMPLETED     | cancel-future-occurrences, stop-generation         | STAFF, SYSTEM          |
 * | AWAITING_PAYMENT, ACTIVE,    | CANCEL          |                 | CANCELLED     | cancel-future-occurrences, stop-generation         | STAFF, SYSTEM          |
 * |   TRIAL, PAUSED              |                 |                 |               |                                                    |                        |
 * | NOTICE_PERIOD                | CANCEL          |                 | CANCELLED     | cancel-future-occurrences, stop-generation         | STAFF                  |
 * </pre>
 * Billing confirms the first payment (or a gateway event through it). Pausing and resuming come
 * from an applied pause request (its timers) or from operations. How long a trial or a notice
 * period lasts is placement work, which waits for the employment model (Plan decision D1); the
 * rows only record the statuses. A paused agreement is resumed or cancelled, not completed.
 * <p>
 * Completing or cancelling cancels the agreement's future occurrences that have no lock reason,
 * inside the lock window too (the window guards customers' changes, not the end of the
 * agreement). Occurrences with a lock reason (assigned, notified, invoiced) or no longer scheduled
 * stay, and are reported in {@link OccurrencesGenerated#keptLocked()} for operations.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 5): whether
 * occurrences with a lock reason are cancelled too when an agreement completes or is cancelled,
 * whether an agreement in its notice period may be cancelled (built for staff only), and whether
 * a paused agreement may complete (built: it cannot; it is resumed or cancelled). Owner question 6:
 * an agreement awaiting payment generates occurrences and never expires; whether it should wait
 * for payment, or expire after a deadline, is open.
 */
final class AgreementLifecycle {

	/** What the guards read. */
	record Context(AgreementKind kind) {

	}

	static final Guard<Context> IS_PLACEMENT = Guard.of("is-placement",
			context -> context.kind() == AgreementKind.PLACEMENT);

	static final Guard<Context> NOT_A_PLACEMENT = Guard.of("not-a-placement",
			context -> context.kind() != AgreementKind.PLACEMENT);

	/** Cancel the agreement's unlocked future occurrences; report the locked ones. */
	static final SideEffect CANCEL_FUTURE_OCCURRENCES = SideEffect.named("cancel-future-occurrences");

	/** Stop rolling generation. */
	static final SideEffect STOP_GENERATION = SideEffect.named("stop-generation");

	static final TransitionTable<AgreementStatus, AgreementEvent, Context> TABLE = TransitionTable
		.builder("scheduling.agreement", AgreementStatus.class, AgreementEvent.class, Context.class)
		.transition(AgreementStatus.AWAITING_PAYMENT, AgreementEvent.CONFIRM_PAYMENT, AgreementStatus.ACTIVE)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(NOT_A_PLACEMENT)
		.add()
		.transition(AgreementStatus.AWAITING_PAYMENT, AgreementEvent.START_TRIAL, AgreementStatus.TRIAL)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(IS_PLACEMENT)
		.add()
		.transition(AgreementStatus.TRIAL, AgreementEvent.END_TRIAL, AgreementStatus.ACTIVE)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(AgreementStatus.ACTIVE, AgreementEvent.PAUSE, AgreementStatus.PAUSED)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(AgreementStatus.PAUSED, AgreementEvent.RESUME, AgreementStatus.ACTIVE)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(AgreementStatus.ACTIVE, AgreementEvent.GIVE_NOTICE, AgreementStatus.NOTICE_PERIOD)
		.allowedActors(CUSTOMER, STAFF)
		.guard(IS_PLACEMENT)
		.add()
		.transition(AgreementStatus.ACTIVE, AgreementEvent.COMPLETE, AgreementStatus.COMPLETED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.NOTICE_PERIOD, AgreementEvent.COMPLETE, AgreementStatus.COMPLETED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.AWAITING_PAYMENT, AgreementEvent.CANCEL, AgreementStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.ACTIVE, AgreementEvent.CANCEL, AgreementStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.TRIAL, AgreementEvent.CANCEL, AgreementStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.PAUSED, AgreementEvent.CANCEL, AgreementStatus.CANCELLED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.transition(AgreementStatus.NOTICE_PERIOD, AgreementEvent.CANCEL, AgreementStatus.CANCELLED)
		.allowedActors(STAFF)
		.sideEffects(CANCEL_FUTURE_OCCURRENCES, STOP_GENERATION)
		.add()
		.build();

	private AgreementLifecycle() {
	}

}
