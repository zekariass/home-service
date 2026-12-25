package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.booking.persistence.OfferEntity;
import com.homeservice.api.booking.persistence.OfferRepository;
import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.OfferVersionRepository;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Applies the booking transition tables ({@link RequestLifecycle}, {@link OfferLifecycle}) inside
 * the caller's transaction: the table decides, the record stores the new status, the status
 * history records it, an event says so after commit, and the row's side effects run, each by its
 * name. Nothing else in the module changes a status.
 * <p>
 * The caller holds the request's row lock (and then the offer's), so the transitions of one
 * request run one after the other.
 */
@Component
class BookingWorkflow {

	static final Actor SYSTEM = Actor.system("booking");

	private final OfferRepository offers;

	private final OfferVersionRepository versions;

	private final StatusHistory history;

	private final Timers timers;

	private final BusinessCalendarService calendar;

	private final MarketService markets;

	private final BookingProperties properties;

	private final AgreementCreation agreementCreation;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	BookingWorkflow(OfferRepository offers, OfferVersionRepository versions, StatusHistory history, Timers timers,
			BusinessCalendarService calendar, MarketService markets, BookingProperties properties,
			AgreementCreation agreementCreation, ApplicationEventPublisher events, Clock clock) {
		this.offers = offers;
		this.versions = versions;
		this.history = history;
		this.timers = timers;
		this.calendar = calendar;
		this.markets = markets;
		this.properties = properties;
		this.agreementCreation = agreementCreation;
		this.events = events;
		this.clock = clock;
	}

	/** Records a new request's initial status (DRAFT). */
	void requestCreated(RequestEntity request, Actor actor, String source) {
		this.history.recordTransition(StatusChange.created(BookingRecords.REQUEST, request.id(), MarketScope.require(),
				request.getStatus(), "CREATE", actor, source, null, this.clock.instant()));
	}

	/** Records a new offer version's initial status (DRAFT). */
	void versionCreated(OfferVersionEntity version, Actor actor, String source) {
		this.history.recordTransition(StatusChange.created(BookingRecords.OFFER_VERSION, version.id(),
				MarketScope.require(), version.getStatus(), "CREATE", actor, source, null, this.clock.instant()));
	}

	/**
	 * Applies a request event and runs its side effects.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * refuses it
	 */
	TransitionResult<RequestStatus, RequestEvent> request(RequestEntity request, RequestEvent event, Actor actor,
			RequestLifecycle.Context context, String source, @Nullable String reason) {
		TransitionResult<RequestStatus, RequestEvent> result = applyRequest(request, event, actor, context, source,
				reason);
		for (SideEffect effect : result.sideEffects()) {
			runRequestEffect(effect, result, request, source);
		}
		return result;
	}

	/**
	 * The core of {@link #request}: the table decides, the request stores the status, the history
	 * records it and an event says so. The side effects are the caller's (the transition table
	 * tests use this directly).
	 */
	TransitionResult<RequestStatus, RequestEvent> applyRequest(RequestEntity request, RequestEvent event, Actor actor,
			RequestLifecycle.Context context, String source, @Nullable String reason) {
		TransitionResult<RequestStatus, RequestEvent> result = RequestLifecycle.TABLE.apply(request.getStatus(), event,
				actor, context);
		request.moveTo(result.to());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(BookingRecords.REQUEST, request.id(), marketId, result, source, reason,
				this.clock.instant());
		this.events.publishEvent(new RequestStatusChanged(UuidV7.next(), marketId, request.id(),
				request.getCustomerId(), result.from(), result.to()));
		return result;
	}

	/**
	 * Applies an offer version event and runs its side effects.
	 * @param stamp records the transition's own data on the version (for example its sending
	 * time), after the status and before the side effects
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * refuses it
	 */
	TransitionResult<OfferStatus, OfferEvent> version(RequestEntity request, OfferEntity offer,
			OfferVersionEntity version, OfferEvent event, Actor actor, String source, @Nullable String reason,
			Consumer<OfferVersionEntity> stamp) {
		Instant now = this.clock.instant();
		TransitionResult<OfferStatus, OfferEvent> result = OfferLifecycle.TABLE.apply(version.getStatus(), event,
				actor, new OfferLifecycle.Context(now, version.getExpiresAt()));
		if (result.sideEffects().contains(OfferLifecycle.SUPERSEDE_SENT_VERSION)) {
			// Before this version becomes SENT: an offer has at most one SENT version (unique index).
			Optional<OfferVersionEntity> sent = this.versions.findByOfferIdAndStatus(offer.id(), OfferStatus.SENT);
			if (sent.isPresent()) {
				version(request, offer, sent.get(), OfferEvent.SUPERSEDE, SYSTEM, BookingRecords.SYSTEM_SOURCE, null,
						superseded -> superseded.decided(now));
				this.versions.flush();
			}
		}
		AgreementCreation.Created created = null;
		if (result.sideEffects().contains(OfferLifecycle.CREATE_AGREEMENT_AND_FIRST_INVOICE)) {
			// Before the version becomes ACCEPTED: an accepted version names its agreement and
			// invoice (database check), and creating them reads the database, which flushes.
			created = this.agreementCreation.create(request, version, actor, source, now);
		}
		store(result, request, offer, version, source, reason, now);
		if (created != null) {
			version.accepted(now, created.agreement().id(), created.invoice().id());
			this.events.publishEvent(new OfferAccepted(UuidV7.next(), MarketScope.require(), offer.id(),
					version.getNumber(), request.id(), created.agreement().id(), created.invoice().id()));
		}
		stamp.accept(version);
		for (SideEffect effect : result.sideEffects()) {
			runVersionEffect(effect, actor, source, request, offer, version, now);
		}
		return result;
	}

	/**
	 * The core of {@link #version}: the table decides, the version stores the status, the offer's
	 * version is bumped, the history records it and an event says so. The side effects are the
	 * caller's (the transition table tests use this directly).
	 */
	TransitionResult<OfferStatus, OfferEvent> applyVersion(RequestEntity request, OfferEntity offer,
			OfferVersionEntity version, OfferEvent event, Actor actor, String source, @Nullable String reason) {
		Instant now = this.clock.instant();
		TransitionResult<OfferStatus, OfferEvent> result = OfferLifecycle.TABLE.apply(version.getStatus(), event,
				actor, new OfferLifecycle.Context(now, version.getExpiresAt()));
		store(result, request, offer, version, source, reason, now);
		return result;
	}

	private void store(TransitionResult<OfferStatus, OfferEvent> result, RequestEntity request, OfferEntity offer,
			OfferVersionEntity version, String source, @Nullable String reason, Instant now) {
		version.moveTo(result.to());
		offer.changed(now);
		UUID marketId = MarketScope.require();
		this.history.recordTransition(BookingRecords.OFFER_VERSION, version.id(), marketId, result, source, reason,
				now);
		this.events.publishEvent(new OfferVersionStatusChanged(UuidV7.next(), marketId, offer.id(), request.id(),
				request.getCustomerId(), version.getNumber(), result.from(), result.to()));
	}

	private void runRequestEffect(SideEffect effect, TransitionResult<RequestStatus, RequestEvent> result,
			RequestEntity request, String source) {
		BookingProperties.Market market = this.properties.market(this.markets.currentMarket().code());
		switch (effect.name()) {
			case "start-first-response-sla" -> request.sla(SlaKind.FIRST_RESPONSE,
					this.calendar.businessDeadline(market.firstResponseSla()));
			case "start-quote-sla" -> {
				// From SUBMITTED the customer was told offerExpectedBy at submission; after a
				// clarification or a returned offer the quote time starts again.
				Instant due = request.getOfferExpectedBy();
				if (result.from() != RequestStatus.SUBMITTED || due == null) {
					due = this.calendar.businessDeadline(market.quoteSla());
					request.expectOfferBy(due);
				}
				request.sla(SlaKind.QUOTE, due);
			}
			case "stop-sla" -> request.sla(null, null);
			case "withdraw-offer-versions" -> withdrawOpenVersions(request, source);
			default -> throw new IllegalStateException("No handler for request side effect " + effect.name());
		}
	}

	private void withdrawOpenVersions(RequestEntity request, String source) {
		Optional<OfferEntity> offer = this.offers.lockByRequestId(request.id());
		if (offer.isEmpty()) {
			return;
		}
		List<OfferVersionEntity> open = this.versions.findByOfferIdOrderByNumberDesc(offer.get().id()).stream()
			.filter(version -> version.getStatus() == OfferStatus.DRAFT || version.getStatus() == OfferStatus.SENT)
			.toList();
		Instant now = this.clock.instant();
		for (OfferVersionEntity version : open) {
			version(request, offer.get(), version, OfferEvent.WITHDRAW_WITH_REQUEST, SYSTEM, source, null,
					withdrawn -> withdrawn.decided(now));
		}
	}

	private void runVersionEffect(SideEffect effect, Actor actor, String source, RequestEntity request,
			OfferEntity offer, OfferVersionEntity version, Instant now) {
		switch (effect.name()) {
			case "supersede-sent-version" -> {
				// Done before the status changed (see version).
			}
			case "schedule-expiry" -> this.timers.schedule(TimerRequest
				.of(TimerTarget.of(BookingRecords.OFFER_VERSION, version.id()), BookingRecords.EXPIRE_ACTION,
						requireExpiry(version))
				.withIdempotencyKey(BookingRecords.expiryKey(offer.id(), version.getNumber())));
			case "cancel-expiry" -> this.timers.cancel(TimerTarget.of(BookingRecords.OFFER_VERSION, version.id()),
					BookingRecords.EXPIRE_ACTION);
			case "discard-open-draft" -> this.versions.findByOfferIdAndStatus(offer.id(), OfferStatus.DRAFT)
				.ifPresent(draft -> version(request, offer, draft, OfferEvent.SUPERSEDE, SYSTEM,
						BookingRecords.SYSTEM_SOURCE, null, discarded -> discarded.decided(now)));
			case "request-offer-sent" -> requestReacts(request, RequestEvent.OFFER_SENT);
			case "request-offer-accepted" -> requestReacts(request, RequestEvent.OFFER_ACCEPTED);
			case "request-offer-rejected" -> requestReacts(request, RequestEvent.OFFER_REJECTED);
			case "request-offer-expired" -> requestReacts(request, RequestEvent.OFFER_EXPIRED);
			case "request-offer-withdrawn" -> requestReacts(request, RequestEvent.OFFER_WITHDRAWN);
			case "create-agreement-and-first-invoice" -> {
				// Done before the status changed (see version).
			}
			default -> throw new IllegalStateException("No handler for offer side effect " + effect.name());
		}
	}

	private void requestReacts(RequestEntity request, RequestEvent event) {
		request(request, event, SYSTEM, RequestLifecycle.Context.NONE, BookingRecords.SYSTEM_SOURCE, null);
	}

	private static Instant requireExpiry(OfferVersionEntity version) {
		Instant expiresAt = version.getExpiresAt();
		if (expiresAt == null) {
			throw new IllegalStateException("A sent version has an expiry time");
		}
		return expiresAt;
	}

}
