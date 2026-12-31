package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentStatus.ACCEPTED;
import static com.homeservice.api.assignment.AssignmentStatus.AWAITING_RESPONSE;
import static com.homeservice.api.assignment.AssignmentStatus.CANCELLED;
import static com.homeservice.api.assignment.AssignmentStatus.CANDIDATE_IDENTIFIED;
import static com.homeservice.api.assignment.AssignmentStatus.DECLINED;
import static com.homeservice.api.assignment.AssignmentStatus.EXPIRED;
import static com.homeservice.api.assignment.AssignmentStatus.OFFERED;
import static com.homeservice.api.assignment.AssignmentStatus.RELEASED;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The assignment's transition table (assignment.yaml STATUS DOMAINS "Assignment"; Design §8.5).
 * Every status change of an assignment goes through it, in {@link AssignmentService}'s transaction,
 * with its StatusHistory row. The guards read what the service established under the locks: the
 * checks that answer with their own problem (blockers, flags, the agreement, the approval) run before
 * the table, and the table refuses whatever reaches it without them.
 * <p>
 * OPEN-QUESTION (P1.C0-C, Q2; https://github.com/zekariass/home-service/pull/50): Design §8.5 lists
 * the eight states but not their transitions. Placeholder: the contract's proposed rows, below.
 *
 * <pre>
 * | from                                   | event              | to                | actors                  | guard            |
 * | CANDIDATE_IDENTIFIED                   | OFFER              | AWAITING_RESPONSE | STAFF, SYSTEM           | offer-now        |
 * | CANDIDATE_IDENTIFIED                   | OFFER_DEFERRED     | OFFERED           | STAFF, SYSTEM           | offer-deferred   |
 * | CANDIDATE_IDENTIFIED                   | RECORD_ACCEPTANCE  | ACCEPTED          | STAFF                   | acceptable       |
 * | CANDIDATE_IDENTIFIED                   | RECORD_DECLINE     | DECLINED          | STAFF                   |                  |
 * | CANDIDATE_IDENTIFIED                   | LAPSE              | EXPIRED           | SYSTEM                  |                  |
 * | OFFERED                                | OPEN_WINDOW        | AWAITING_RESPONSE | SYSTEM                  |                  |
 * | OFFERED, AWAITING_RESPONSE             | ACCEPT             | ACCEPTED          | PROVIDER, STAFF         | acceptable       |
 * | OFFERED, AWAITING_RESPONSE             | DECLINE            | DECLINED          | PROVIDER, STAFF         |                  |
 * | OFFERED, AWAITING_RESPONSE             | EXPIRE             | EXPIRED           | SYSTEM, STAFF           |                  |
 * | CANDIDATE_IDENTIFIED, OFFERED, AWAITING_RESPONSE | CANCEL   | CANCELLED         | STAFF, SYSTEM           |                  |
 * | CANDIDATE_IDENTIFIED, OFFERED, AWAITING_RESPONSE | OCCURRENCE_CHANGED | CANCELLED | SYSTEM              |                  |
 * | ACCEPTED                               | RELEASE            | RELEASED          | STAFF, SYSTEM           | releasable       |
 * | ACCEPTED                               | WITHDRAW           | RELEASED          | PROVIDER                | withdrawable     |
 * | ACCEPTED                               | REPLACED           | RELEASED          | SYSTEM                  |                  |
 * | ACCEPTED                               | OCCURRENCE_CHANGED | RELEASED          | SYSTEM                  |                  |
 * </pre>
 * SYSTEM offers are the conversion of a booking hold and the automatic runs (P1.C1b-2, P1.C3).
 */
final class AssignmentLifecycle {

	static final String RECORD_TYPE = "assignment.assignment";

	/**
	 * What the guards read, as the service established it.
	 * @param holdActive the assignment's hold is ACTIVE and before its {@code expiresAt}
	 * @param approvalSettled no enhanced-tier override approval is PENDING or REJECTED
	 * @param quietHours the offer is made inside the market's offer quiet hours
	 * @param beforeRespondBy {@code respondBy} has not passed, or staff record an answer they confirmed
	 * @param occurrenceAllows the occurrence's status allows this step for the slot's role, and its
	 * {@code endsAt} has not passed; for a provider's withdrawal, the occurrence is SCHEDULED or
	 * PROVIDER_CONFIRMED and its {@code startsAt} has not passed (PROVIDER WITHDRAWAL)
	 */
	record Context(boolean holdActive, boolean approvalSettled, boolean quietHours, boolean beforeRespondBy,
			boolean occurrenceAllows) {

		/** For the rows without a guard. */
		static final Context NONE = new Context(false, false, false, false, false);

	}

	static final Guard<Context> OFFER_NOW = Guard.of("offer-now",
			context -> context.holdActive() && context.approvalSettled() && !context.quietHours()
					&& context.occurrenceAllows());

	static final Guard<Context> OFFER_DEFERRED = Guard.of("offer-deferred",
			context -> context.holdActive() && context.approvalSettled() && context.quietHours()
					&& context.occurrenceAllows());

	static final Guard<Context> ACCEPTABLE = Guard.of("acceptable",
			context -> context.holdActive() && context.approvalSettled() && context.beforeRespondBy()
					&& context.occurrenceAllows());

	static final Guard<Context> RELEASABLE = Guard.of("releasable", Context::occurrenceAllows);

	static final Guard<Context> WITHDRAWABLE = Guard.of("withdrawable", Context::occurrenceAllows);

	static final TransitionTable<AssignmentStatus, AssignmentEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, AssignmentStatus.class, AssignmentEvent.class, Context.class)
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.OFFER, AWAITING_RESPONSE)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.guard(OFFER_NOW)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.OFFER_DEFERRED, OFFERED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.guard(OFFER_DEFERRED)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.RECORD_ACCEPTANCE, ACCEPTED)
		.allowedActors(ActorType.STAFF)
		.guard(ACCEPTABLE)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.RECORD_DECLINE, DECLINED)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.LAPSE, EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(OFFERED, AssignmentEvent.OPEN_WINDOW, AWAITING_RESPONSE)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(OFFERED, AssignmentEvent.ACCEPT, ACCEPTED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF)
		.guard(ACCEPTABLE)
		.add()
		.transition(AWAITING_RESPONSE, AssignmentEvent.ACCEPT, ACCEPTED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF)
		.guard(ACCEPTABLE)
		.add()
		.transition(OFFERED, AssignmentEvent.DECLINE, DECLINED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF)
		.add()
		.transition(AWAITING_RESPONSE, AssignmentEvent.DECLINE, DECLINED)
		.allowedActors(ActorType.PROVIDER, ActorType.STAFF)
		.add()
		.transition(OFFERED, AssignmentEvent.EXPIRE, EXPIRED)
		.allowedActors(ActorType.SYSTEM, ActorType.STAFF)
		.add()
		.transition(AWAITING_RESPONSE, AssignmentEvent.EXPIRE, EXPIRED)
		.allowedActors(ActorType.SYSTEM, ActorType.STAFF)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.CANCEL, CANCELLED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.add()
		.transition(OFFERED, AssignmentEvent.CANCEL, CANCELLED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.add()
		.transition(AWAITING_RESPONSE, AssignmentEvent.CANCEL, CANCELLED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.add()
		.transition(CANDIDATE_IDENTIFIED, AssignmentEvent.OCCURRENCE_CHANGED, CANCELLED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(OFFERED, AssignmentEvent.OCCURRENCE_CHANGED, CANCELLED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(AWAITING_RESPONSE, AssignmentEvent.OCCURRENCE_CHANGED, CANCELLED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(ACCEPTED, AssignmentEvent.RELEASE, RELEASED)
		.allowedActors(ActorType.STAFF, ActorType.SYSTEM)
		.guard(RELEASABLE)
		.add()
		.transition(ACCEPTED, AssignmentEvent.WITHDRAW, RELEASED)
		.allowedActors(ActorType.PROVIDER)
		.guard(WITHDRAWABLE)
		.add()
		.transition(ACCEPTED, AssignmentEvent.REPLACED, RELEASED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(ACCEPTED, AssignmentEvent.OCCURRENCE_CHANGED, RELEASED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.build();

	private AssignmentLifecycle() {
	}

}
