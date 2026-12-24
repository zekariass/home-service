package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.shared.statemachine.ActorType.CUSTOMER;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The change-request transition table (Design §8.5: requested, approved, declined, expired,
 * applied). A request is recorded as {@code REQUESTED}.
 * <pre>
 * | From      | Event            | Guard                   | To       | Side effects        | Actors                  |
 * | REQUESTED | APPROVE          | decided-by-operations   | APPROVED | cancel-expiry-timer | STAFF, SYSTEM           |
 * | REQUESTED | DECLINE          | decided-by-operations   | DECLINED | cancel-expiry-timer | STAFF, SYSTEM           |
 * | REQUESTED | CUSTOMER_APPROVE | decided-by-customer     | APPROVED | cancel-expiry-timer | CUSTOMER                |
 * | REQUESTED | CUSTOMER_DECLINE | decided-by-customer     | DECLINED | cancel-expiry-timer | CUSTOMER                |
 * | REQUESTED | EXPIRE           |                         | EXPIRED  |                     | SYSTEM                  |
 * | APPROVED  | APPLY            | target-still-changeable | APPLIED  | apply-change        | SYSTEM                  |
 * </pre>
 * Who decides depends on the kind ({@link ChangeRequestKind#decidedByCustomer()}): the customer
 * approves an extension's charge (Design §6.6), operations everything else (Plan P1.R1:
 * "ops-recorded change requests"). The platform applies an approved change at once, in the
 * same transaction, so an approved request whose target can no longer change is not approved
 * either. Applying is the system's act, whoever approved: the occurrence and agreement tables it
 * drives accept only staff and the system, and the request's history already names the approver.
 */
final class ChangeRequestLifecycle {

	/**
	 * What the guards read.
	 *
	 * @param kind the request's kind
	 * @param targetChangeable whether its occurrence or agreement can still take the change
	 */
	record Context(ChangeRequestKind kind, boolean targetChangeable) {

	}

	static final Guard<Context> DECIDED_BY_OPERATIONS = Guard.of("decided-by-operations",
			context -> !context.kind().decidedByCustomer());

	static final Guard<Context> DECIDED_BY_CUSTOMER = Guard.of("decided-by-customer",
			context -> context.kind().decidedByCustomer());

	static final Guard<Context> TARGET_STILL_CHANGEABLE = Guard.of("target-still-changeable",
			Context::targetChangeable);

	/** Cancel the request's expiry timer. */
	static final SideEffect CANCEL_EXPIRY_TIMER = SideEffect.named("cancel-expiry-timer");

	/** Make the change. */
	static final SideEffect APPLY_CHANGE = SideEffect.named("apply-change");

	static final TransitionTable<ChangeRequestStatus, ChangeRequestEvent, Context> TABLE = TransitionTable
		.builder("scheduling.change-request", ChangeRequestStatus.class, ChangeRequestEvent.class, Context.class)
		.transition(ChangeRequestStatus.REQUESTED, ChangeRequestEvent.APPROVE, ChangeRequestStatus.APPROVED)
		.allowedActors(STAFF, SYSTEM)
		.guard(DECIDED_BY_OPERATIONS)
		.sideEffects(CANCEL_EXPIRY_TIMER)
		.add()
		.transition(ChangeRequestStatus.REQUESTED, ChangeRequestEvent.DECLINE, ChangeRequestStatus.DECLINED)
		.allowedActors(STAFF, SYSTEM)
		.guard(DECIDED_BY_OPERATIONS)
		.sideEffects(CANCEL_EXPIRY_TIMER)
		.add()
		.transition(ChangeRequestStatus.REQUESTED, ChangeRequestEvent.CUSTOMER_APPROVE, ChangeRequestStatus.APPROVED)
		.allowedActors(CUSTOMER)
		.guard(DECIDED_BY_CUSTOMER)
		.sideEffects(CANCEL_EXPIRY_TIMER)
		.add()
		.transition(ChangeRequestStatus.REQUESTED, ChangeRequestEvent.CUSTOMER_DECLINE, ChangeRequestStatus.DECLINED)
		.allowedActors(CUSTOMER)
		.guard(DECIDED_BY_CUSTOMER)
		.sideEffects(CANCEL_EXPIRY_TIMER)
		.add()
		.transition(ChangeRequestStatus.REQUESTED, ChangeRequestEvent.EXPIRE, ChangeRequestStatus.EXPIRED)
		.allowedActors(SYSTEM)
		.add()
		.transition(ChangeRequestStatus.APPROVED, ChangeRequestEvent.APPLY, ChangeRequestStatus.APPLIED)
		.allowedActors(SYSTEM)
		.guard(TARGET_STILL_CHANGEABLE)
		.sideEffects(APPLY_CHANGE)
		.add()
		.build();

	private ChangeRequestLifecycle() {
	}

}
