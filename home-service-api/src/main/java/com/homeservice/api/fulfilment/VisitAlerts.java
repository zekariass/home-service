package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.fulfilment.persistence.VisitAlertEntity;
import com.homeservice.api.fulfilment.persistence.VisitAlertRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Raises and resolves visit alerts, in the caller's transaction, with their StatusHistory
 * ({@link VisitAlertLifecycle}). At most one alert of each kind is unresolved per visit: raising a
 * kind that is already unresolved changes nothing. The caller holds the visit's row lock.
 */
@Component
class VisitAlerts {

	static final Actor SYSTEM = Actor.system("fulfilment");

	private final VisitAlertRepository alerts;

	private final StatusHistory history;

	VisitAlerts(VisitAlertRepository alerts, StatusHistory history) {
		this.alerts = alerts;
		this.history = history;
	}

	/** Raises an alert of this kind on the visit, unless one is unresolved. */
	@Transactional(propagation = Propagation.MANDATORY)
	Optional<VisitAlertEntity> raise(VisitEntity visit, VisitAlertKind kind, String source, Instant now) {
		Optional<VisitAlertEntity> raised = insert(visit, kind, now);
		raised.ifPresent(alert -> recordRaised(alert, source, now));
		return raised;
	}

	/**
	 * As {@link #raise}, keeping its history entry back: the caller runs the returned entry once its
	 * own row changes are done, so StatusHistory comes last (package documentation, "Lock order").
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Runnable raiseLater(VisitEntity visit, VisitAlertKind kind, String source, Instant now) {
		Optional<VisitAlertEntity> raised = insert(visit, kind, now);
		return () -> raised.ifPresent(alert -> recordRaised(alert, source, now));
	}

	/** Resolves the visit's unresolved alert of this kind as the system, if there is one. */
	@Transactional(propagation = Propagation.MANDATORY)
	void resolveBySystem(VisitEntity visit, VisitAlertKind kind, VisitAlertOutcome outcome, String source,
			Instant now) {
		resolveBySystemLater(visit, kind, outcome, source, now).run();
	}

	/** As {@link #resolveBySystem}, keeping its history entry back (see {@link #raiseLater}). */
	@Transactional(propagation = Propagation.MANDATORY)
	Runnable resolveBySystemLater(VisitEntity visit, VisitAlertKind kind, VisitAlertOutcome outcome, String source,
			Instant now) {
		Optional<VisitAlertEntity> found = unresolved(visit, kind);
		Optional<TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event>> result = found
			.map(alert -> resolveRow(alert, outcome, SYSTEM, null, null, now));
		return () -> found.ifPresent(alert -> this.history.recordTransition(FulfilmentRecords.ALERT, alert.id(),
				MarketScope.require(), result.orElseThrow(), source, outcome.name(), now));
	}

	private Optional<VisitAlertEntity> insert(VisitEntity visit, VisitAlertKind kind, Instant now) {
		if (unresolved(visit, kind).isPresent()) {
			return Optional.empty();
		}
		return Optional
			.of(this.alerts.saveAndFlush(new VisitAlertEntity(visit.id(), visit.getOccurrenceId(), kind, now)));
	}

	private void recordRaised(VisitAlertEntity alert, String source, Instant now) {
		this.history.recordTransition(StatusChange.created(FulfilmentRecords.ALERT, alert.id(), MarketScope.require(),
				VisitAlertStatus.OPEN, "RAISE", SYSTEM, source, alert.getKind().name(), now));
	}

	/** Resolves every unresolved alert of the visit as the system (the occurrence closed). */
	@Transactional(propagation = Propagation.MANDATORY)
	void resolveAllBySystem(VisitEntity visit, VisitAlertOutcome outcome, String source, Instant now) {
		this.alerts.findByVisitIdAndStatusNot(visit.id(), VisitAlertStatus.RESOLVED)
			.forEach(alert -> resolve(alert, outcome, SYSTEM, null, null, source, now));
	}

	/** Applies RESOLVE to an alert (staff or system) and records it. */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> resolve(VisitAlertEntity alert,
			VisitAlertOutcome outcome, Actor actor, @Nullable UUID staffUserId, @Nullable String note, String source,
			Instant now) {
		TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> result = resolveRow(alert, outcome, actor,
				staffUserId, note, now);
		this.history.recordTransition(FulfilmentRecords.ALERT, alert.id(), MarketScope.require(), result, source,
				outcome.name(), now);
		return result;
	}

	private TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> resolveRow(VisitAlertEntity alert,
			VisitAlertOutcome outcome, Actor actor, @Nullable UUID staffUserId, @Nullable String note, Instant now) {
		TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> result = VisitAlertLifecycle.TABLE
			.apply(alert.getStatus(), VisitAlertLifecycle.Event.RESOLVE, actor, VisitAlertLifecycle.Context.NONE);
		alert.resolve(result.to(), outcome, staffUserId, now, note);
		this.alerts.flush();
		return result;
	}

	/** Applies ACKNOWLEDGE to an alert and records it. */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> acknowledge(VisitAlertEntity alert, Actor actor,
			UUID staffUserId, String source, Instant now) {
		TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> result = VisitAlertLifecycle.TABLE
			.apply(alert.getStatus(), VisitAlertLifecycle.Event.ACKNOWLEDGE, actor, VisitAlertLifecycle.Context.NONE);
		alert.acknowledge(result.to(), staffUserId, now);
		this.alerts.flush();
		this.history.recordTransition(FulfilmentRecords.ALERT, alert.id(), MarketScope.require(), result, source, null,
				now);
		return result;
	}

	private Optional<VisitAlertEntity> unresolved(VisitEntity visit, VisitAlertKind kind) {
		return this.alerts.findByVisitIdAndKindAndStatusNot(visit.id(), kind, VisitAlertStatus.RESOLVED);
	}

}
