package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Applies the occurrence transition table: the new status, its history row and the event, in
 * the caller's transaction. Every occurrence status change in this module goes through here.
 */
@Component
class OccurrenceTransitions {

	private final StatusHistory history;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	OccurrenceTransitions(StatusHistory history, ApplicationEventPublisher events, Clock clock) {
		this.history = history;
		this.events = events;
		this.clock = clock;
	}

	/** Records a new occurrence's initial status, the first entry of its history. */
	@Transactional(propagation = Propagation.MANDATORY)
	void recordCreated(OccurrenceEntity occurrence, String event, Actor actor, String source, @Nullable String reason) {
		this.history.recordTransition(StatusChange.created(SchedulingRecords.OCCURRENCE, occurrence.id(),
				MarketScope.require(), occurrence.getStatus(), event, actor, source, reason, this.clock.instant()));
	}

	/**
	 * Applies one event to an occurrence.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * rejects it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<OccurrenceStatus, OccurrenceEvent> apply(OccurrenceEntity occurrence, OccurrenceEvent event,
			Actor actor, String source, @Nullable String reason, @Nullable UUID changeRequestId) {
		return apply(occurrence, event, OccurrenceLifecycle.Context.NONE, actor, source, reason, changeRequestId);
	}

	/**
	 * Applies one event with the context its guards read (the visit-day rows).
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * rejects it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<OccurrenceStatus, OccurrenceEvent> apply(OccurrenceEntity occurrence, OccurrenceEvent event,
			OccurrenceLifecycle.Context context, Actor actor, String source, @Nullable String reason,
			@Nullable UUID changeRequestId) {
		TransitionResult<OccurrenceStatus, OccurrenceEvent> result = OccurrenceLifecycle.TABLE
			.apply(occurrence.getStatus(), event, actor, context);
		occurrence.moveTo(result.to());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(SchedulingRecords.OCCURRENCE, occurrence.id(), marketId, result, source, reason,
				this.clock.instant());
		this.events.publishEvent(new OccurrenceStatusChanged(UuidV7.next(), marketId, occurrence.getAgreementId(),
				occurrence.id(), result.from(), result.to(), changeRequestId));
		return result;
	}

}
