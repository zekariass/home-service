package com.homeservice.api.booking;

import static com.homeservice.api.booking.OfferStatus.ACCEPTED;
import static com.homeservice.api.booking.OfferStatus.DRAFT;
import static com.homeservice.api.booking.OfferStatus.EXPIRED;
import static com.homeservice.api.booking.OfferStatus.REJECTED;
import static com.homeservice.api.booking.OfferStatus.SENT;
import static com.homeservice.api.booking.OfferStatus.SUPERSEDED;
import static com.homeservice.api.booking.OfferStatus.WITHDRAWN;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The transition table of an offer version (Design §8.5): each version of an offer has the offer
 * statuses. The rows are the contract's proposed transitions (booking.yaml, "Status domains").
 * <pre>
 * | From  | Event                 | Guard          | To         | Side effects                                                                     | Actors           |
 * | DRAFT | SEND                  |                | SENT       | supersede-sent-version, schedule-expiry, request-offer-sent                      | STAFF            |
 * | SENT  | SUPERSEDE             |                | SUPERSEDED | cancel-expiry                                                                    | SYSTEM           |
 * | DRAFT | SUPERSEDE             |                | SUPERSEDED |                                                                                  | SYSTEM           |
 * | SENT  | ACCEPT                | before-expiry  | ACCEPTED   | cancel-expiry, discard-open-draft, request-offer-accepted, create-agreement-and-first-invoice | CUSTOMER |
 * | SENT  | REJECT                | before-expiry  | REJECTED   | cancel-expiry, request-offer-rejected                                            | CUSTOMER         |
 * | SENT  | EXPIRE                | expiry-reached | EXPIRED    | request-offer-expired                                                            | SYSTEM           |
 * | SENT  | WITHDRAW              |                | WITHDRAWN  | cancel-expiry, request-offer-withdrawn                                           | STAFF            |
 * | DRAFT | WITHDRAW              |                | WITHDRAWN  |                                                                                  | STAFF            |
 * | SENT  | WITHDRAW_WITH_REQUEST |                | WITHDRAWN  | cancel-expiry                                                                    | SYSTEM           |
 * | DRAFT | WITHDRAW_WITH_REQUEST |                | WITHDRAWN  |                                                                                  | SYSTEM           |
 * </pre>
 * At most one version of an offer is SENT (the acceptable one) and at most one is an open DRAFT,
 * which partial unique indexes back. Sending a draft supersedes the SENT version first; accepting
 * the SENT version discards the open draft. Only the SENT version can be accepted or rejected, and
 * only before its {@code expiresAt}: the guard holds even when the expiry timer has not fired yet,
 * so a version past its deadline can never be accepted, and so never paid. Staff can never accept
 * for a customer (Design §6.2): the ACCEPT row allows only the customer.
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q16, https://github.com/zekariass/home-service/issues/72): the SENT version stays acceptable while staff prepare a revision,
 * until the revision is sent (placeholder of the contract).
 */
final class OfferLifecycle {

	private OfferLifecycle() {
	}

	/**
	 * What the guards read.
	 * @param now the current time
	 * @param expiresAt the version's deadline to accept and pay, once it was sent
	 */
	record Context(Instant now, @Nullable Instant expiresAt) {

	}

	static final Guard<Context> BEFORE_EXPIRY = Guard.of("before-expiry",
			context -> context.expiresAt() != null && context.now().isBefore(context.expiresAt()));

	static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached",
			context -> context.expiresAt() != null && !context.now().isBefore(context.expiresAt()));

	/** The offer's SENT version, if any, becomes SUPERSEDED (before this one becomes SENT). */
	static final SideEffect SUPERSEDE_SENT_VERSION = SideEffect.named("supersede-sent-version");

	/** The version's expiry timer is scheduled for its {@code expiresAt}. */
	static final SideEffect SCHEDULE_EXPIRY = SideEffect.named("schedule-expiry");

	/** The version's expiry timer is cancelled. */
	static final SideEffect CANCEL_EXPIRY = SideEffect.named("cancel-expiry");

	/** The offer's open draft, if any, is discarded (SUPERSEDED). */
	static final SideEffect DISCARD_OPEN_DRAFT = SideEffect.named("discard-open-draft");

	static final SideEffect REQUEST_OFFER_SENT = SideEffect.named("request-offer-sent");

	static final SideEffect REQUEST_OFFER_ACCEPTED = SideEffect.named("request-offer-accepted");

	static final SideEffect REQUEST_OFFER_REJECTED = SideEffect.named("request-offer-rejected");

	static final SideEffect REQUEST_OFFER_EXPIRED = SideEffect.named("request-offer-expired");

	static final SideEffect REQUEST_OFFER_WITHDRAWN = SideEffect.named("request-offer-withdrawn");

	/**
	 * The agreement is created through the scheduling module and its first invoice issued through
	 * billing, in the acceptance's transaction.
	 */
	static final SideEffect CREATE_AGREEMENT_AND_FIRST_INVOICE = SideEffect.named("create-agreement-and-first-invoice");

	static final TransitionTable<OfferStatus, OfferEvent, Context> TABLE = TransitionTable
		.builder("booking.offer-version", OfferStatus.class, OfferEvent.class, Context.class)
		.transition(DRAFT, OfferEvent.SEND, SENT)
		.allowedActors(ActorType.STAFF)
		.sideEffects(SUPERSEDE_SENT_VERSION, SCHEDULE_EXPIRY, REQUEST_OFFER_SENT)
		.add()
		.transition(SENT, OfferEvent.SUPERSEDE, SUPERSEDED)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(CANCEL_EXPIRY)
		.add()
		.transition(DRAFT, OfferEvent.SUPERSEDE, SUPERSEDED)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.transition(SENT, OfferEvent.ACCEPT, ACCEPTED)
		.allowedActors(ActorType.CUSTOMER)
		.guard(BEFORE_EXPIRY)
		.sideEffects(CANCEL_EXPIRY, DISCARD_OPEN_DRAFT, REQUEST_OFFER_ACCEPTED, CREATE_AGREEMENT_AND_FIRST_INVOICE)
		.add()
		.transition(SENT, OfferEvent.REJECT, REJECTED)
		.allowedActors(ActorType.CUSTOMER)
		.guard(BEFORE_EXPIRY)
		.sideEffects(CANCEL_EXPIRY, REQUEST_OFFER_REJECTED)
		.add()
		.transition(SENT, OfferEvent.EXPIRE, EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.sideEffects(REQUEST_OFFER_EXPIRED)
		.add()
		.transition(SENT, OfferEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.STAFF)
		.sideEffects(CANCEL_EXPIRY, REQUEST_OFFER_WITHDRAWN)
		.add()
		.transition(DRAFT, OfferEvent.WITHDRAW, WITHDRAWN)
		.allowedActors(ActorType.STAFF)
		.add()
		.transition(SENT, OfferEvent.WITHDRAW_WITH_REQUEST, WITHDRAWN)
		.allowedActors(ActorType.SYSTEM)
		.sideEffects(CANCEL_EXPIRY)
		.add()
		.transition(DRAFT, OfferEvent.WITHDRAW_WITH_REQUEST, WITHDRAWN)
		.allowedActors(ActorType.SYSTEM)
		.add()
		.build();

	/** The status a version that has been sent can be revised from (contract `reviseOffer`). */
	static boolean wasSent(OfferStatus status, @Nullable Instant sentAt) {
		return sentAt != null && status != DRAFT;
	}

}
