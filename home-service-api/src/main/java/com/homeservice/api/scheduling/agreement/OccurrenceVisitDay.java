package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The fulfilment module's entry point to the occurrence's visit-day rows (fulfilment.yaml, MODULE
 * OWNERSHIP and VISIT-DAY TRANSITIONS; Plan P1.E1a): depart, undo a departure, check in, start,
 * complete, mark missed and reject a check-in. The occurrence and its single status stay this
 * module's: the status, its StatusHistory row and {@link OccurrenceStatusChanged} are written here,
 * in the caller's transaction, through the one occurrence transition table.
 * <p>
 * <b>Fulfilment's to call, and only fulfilment's.</b> Scheduling does not depend on fulfilment, so
 * the table can re-test only the state, the actor and the {@link VisitDayFacts} the caller passes
 * (the window it checked, the evidence it accepted); fulfilment checks that evidence in its own
 * tables first.
 * <p>
 * <b>Lock order.</b> The occurrence row is step (5) of the cross-module lock order
 * (assignment.yaml CONCURRENCY, fulfilment.yaml): the caller takes its own locks first (its visit
 * row), and the StatusHistory and AuditLog after this call.
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link com.homeservice.api.shared.market.MarketScope}
 * and never enters one.
 */
@Service
public class OccurrenceVisitDay {

	private final AgreementService agreements;

	private final OccurrenceTransitions transitions;

	private final SchedulingProperties properties;

	private final EntityManager entityManager;

	private final Clock clock;

	OccurrenceVisitDay(AgreementService agreements, OccurrenceTransitions transitions, SchedulingProperties properties,
			EntityManager entityManager, Clock clock) {
		this.agreements = agreements;
		this.transitions = transitions;
		this.properties = properties;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	/**
	 * Applies a visit-day event to an occurrence, under its row lock (taken here if the caller has
	 * not taken it), in the caller's transaction.
	 * @param source where the change came from, for the history ({@code provider-app}, {@code admin})
	 * @param reason a reason code for the history, never free text
	 * @return the occurrence after the transition
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * rejects the event: no row from the current status, an actor the row does not allow, or a
	 * guard whose fact does not hold
	 * @throws org.springframework.transaction.IllegalTransactionStateException without a transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OccurrenceView apply(UUID occurrenceId, VisitDayEvent event, Actor actor, VisitDayFacts facts,
			String source, @Nullable String reason) {
		OccurrenceEntity occurrence = this.agreements.occurrenceEntity(occurrenceId);
		this.entityManager.refresh(occurrence, LockModeType.PESSIMISTIC_WRITE);
		this.transitions.apply(occurrence, event.event(), OccurrenceLifecycle.Context.visitDay(facts), actor, source,
				reason, null);
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

}
