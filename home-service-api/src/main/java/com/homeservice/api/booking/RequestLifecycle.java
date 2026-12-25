package com.homeservice.api.booking;

import static com.homeservice.api.booking.RequestStatus.ACCEPTED;
import static com.homeservice.api.booking.RequestStatus.CLARIFICATION_REQUIRED;
import static com.homeservice.api.booking.RequestStatus.DECLINED;
import static com.homeservice.api.booking.RequestStatus.DRAFT;
import static com.homeservice.api.booking.RequestStatus.EXPIRED;
import static com.homeservice.api.booking.RequestStatus.OFFERED;
import static com.homeservice.api.booking.RequestStatus.SUBMITTED;
import static com.homeservice.api.booking.RequestStatus.UNDER_REVIEW;
import static com.homeservice.api.booking.RequestStatus.WITHDRAWN;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The request's transition table (Design §8.5): a request's status covers only its own lifecycle.
 * The rows are the contract's proposed transitions (booking.yaml, "Status domains"; P1.A0-C Q2).
 * <pre>
 * | From                                          | Event                 | Guard             | To                     | Side effects                     | Actors          |
 * | DRAFT                                         | SUBMIT                | started-by-customer | SUBMITTED            | start-first-response-sla         | CUSTOMER        |
 * | DRAFT                                         | SUBMIT_ON_BEHALF      | started-by-staff  | SUBMITTED              | start-first-response-sla         | STAFF           |
 * | SUBMITTED                                     | START_REVIEW          |                   | UNDER_REVIEW           | start-quote-sla                  | STAFF           |
 * | CLARIFICATION_REQUIRED                        | START_REVIEW          |                   | UNDER_REVIEW           | start-quote-sla                  | STAFF           |
 * | UNDER_REVIEW                                  | REQUEST_CLARIFICATION |                   | CLARIFICATION_REQUIRED | stop-sla                         | STAFF           |
 * | CLARIFICATION_REQUIRED                        | RESPOND               |                   | UNDER_REVIEW           | start-quote-sla                  | CUSTOMER        |
 * | UNDER_REVIEW, OFFERED, EXPIRED                | OFFER_SENT            |                   | OFFERED                | stop-sla                         | SYSTEM          |
 * | OFFERED                                       | OFFER_ACCEPTED        |                   | ACCEPTED               |                                  | SYSTEM          |
 * | OFFERED                                       | OFFER_REJECTED        |                   | UNDER_REVIEW           | start-quote-sla                  | SYSTEM          |
 * | OFFERED                                       | OFFER_WITHDRAWN       |                   | UNDER_REVIEW           | start-quote-sla                  | SYSTEM          |
 * | OFFERED                                       | OFFER_EXPIRED         |                   | EXPIRED                |                                  | SYSTEM          |
 * | DRAFT, SUBMITTED, UNDER_REVIEW,               | WITHDRAW              |                   | WITHDRAWN              | stop-sla, withdraw-offer-versions | CUSTOMER, STAFF |
 * |   CLARIFICATION_REQUIRED, OFFERED, EXPIRED    |                       |                   |                        |                                  |                 |
 * | SUBMITTED, UNDER_REVIEW,                      | DECLINE               |                   | DECLINED               | stop-sla, withdraw-offer-versions | STAFF          |
 * |   CLARIFICATION_REQUIRED                      |                       |                   |                        |                                  |                 |
 * </pre>
 * "System" is the booking module reacting to an offer version's transition ({@code OfferLifecycle})
 * or a timer. A request is submitted only by whoever started it: the customer their own draft, staff
 * a draft they started on the customer's behalf (two events, so each (state, event) pair has one
 * row).
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q2, https://github.com/zekariass/home-service/issues/72): the design lists the states but not these transitions; they are the
 * contract's proposal, which the owner confirms. OPEN-QUESTION (P1.A0-C, Q7, https://github.com/zekariass/home-service/issues/72): whether the quote SLA
 * pauses while the request awaits clarification is not settled. Placeholder: the quote SLA is due
 * at {@code offerExpectedBy}, worked out once at submission, and stops (no SLA) while the customer
 * clarifies or an offer is out; the queue shows the same due time again when review resumes.
 */
final class RequestLifecycle {

	private RequestLifecycle() {
	}

	/**
	 * What the guards read.
	 * @param startedByStaff whether an operator started the request on the customer's behalf
	 */
	record Context(boolean startedByStaff) {

		static final Context NONE = new Context(false);

	}

	static final Guard<Context> STARTED_BY_CUSTOMER = Guard.of("started-by-customer", context -> !context.startedByStaff());

	static final Guard<Context> STARTED_BY_STAFF = Guard.of("started-by-staff", Context::startedByStaff);

	/** The first-response SLA starts: due in the market's configured business time. */
	static final SideEffect START_FIRST_RESPONSE_SLA = SideEffect.named("start-first-response-sla");

	/** The quote SLA applies again, due at the request's {@code offerExpectedBy}. */
	static final SideEffect START_QUOTE_SLA = SideEffect.named("start-quote-sla");

	/** No SLA applies in the new state. */
	static final SideEffect STOP_SLA = SideEffect.named("stop-sla");

	/** The offer's SENT version and open draft, if any, are withdrawn with the request (by the system). */
	static final SideEffect WITHDRAW_OFFER_VERSIONS = SideEffect.named("withdraw-offer-versions");

	static final TransitionTable<RequestStatus, RequestEvent, Context> TABLE = TransitionTable
		.builder("booking.request", RequestStatus.class, RequestEvent.class, Context.class)
		.transition(DRAFT, RequestEvent.SUBMIT, SUBMITTED)
		.allowedActors(ActorType.CUSTOMER)
		.guard(STARTED_BY_CUSTOMER)
		.sideEffects(START_FIRST_RESPONSE_SLA)
		.add()
		.transition(DRAFT, RequestEvent.SUBMIT_ON_BEHALF, SUBMITTED)
		.allowedActors(ActorType.STAFF)
		.guard(STARTED_BY_STAFF)
		.sideEffects(START_FIRST_RESPONSE_SLA)
		.add()
		.transition(SUBMITTED, RequestEvent.START_REVIEW, UNDER_REVIEW)
		.allowedActors(ActorType.STAFF)
		.sideEffects(START_QUOTE_SLA)
		.add()
		.transition(CLARIFICATION_REQUIRED, RequestEvent.START_REVIEW, UNDER_REVIEW)
		.allowedActors(ActorType.STAFF)
		.sideEffects(START_QUOTE_SLA)
		.add()
		.transition(UNDER_REVIEW, RequestEvent.REQUEST_CLARIFICATION, CLARIFICATION_REQUIRED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(STOP_SLA)
		.add()
		.transition(CLARIFICATION_REQUIRED, RequestEvent.RESPOND, UNDER_REVIEW)
		.allowedActors(ActorType.CUSTOMER)
		.sideEffects(START_QUOTE_SLA)
		.add()
		.transition(UNDER_REVIEW, RequestEvent.OFFER_SENT, OFFERED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(STOP_SLA)
		.add()
		.transition(OFFERED, RequestEvent.OFFER_SENT, OFFERED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(STOP_SLA)
		.add()
		.transition(EXPIRED, RequestEvent.OFFER_SENT, OFFERED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(STOP_SLA)
		.add()
		.transition(OFFERED, RequestEvent.OFFER_ACCEPTED, ACCEPTED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(OFFERED, RequestEvent.OFFER_REJECTED, UNDER_REVIEW)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(START_QUOTE_SLA)
		.add()
		.transition(OFFERED, RequestEvent.OFFER_WITHDRAWN, UNDER_REVIEW)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(START_QUOTE_SLA)
		.add()
		.transition(OFFERED, RequestEvent.OFFER_EXPIRED, EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(DRAFT, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(SUBMITTED, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(UNDER_REVIEW, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(CLARIFICATION_REQUIRED, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(OFFERED, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(EXPIRED, RequestEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.CUSTOMER, ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(SUBMITTED, RequestEvent.DECLINE, DECLINED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(UNDER_REVIEW, RequestEvent.DECLINE, DECLINED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.transition(CLARIFICATION_REQUIRED, RequestEvent.DECLINE, DECLINED)
		.allowedActors(ActorType.STAFF)
		.sideEffects(STOP_SLA, WITHDRAW_OFFER_VERSIONS)
		.add()
		.build();

}
