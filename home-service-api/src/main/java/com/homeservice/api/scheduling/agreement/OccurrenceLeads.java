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
 * The assignment module's entry point to the occurrence's lead rows (assignment.yaml STATUS
 * DOMAINS; Plan P1.C1): a lead accepted (confirm-provider), the lead released or withdrawn with
 * nobody in their place (release-lead), another provider accepted in the lead's place
 * (replace-lead). The occurrence and its single status stay this module's: the status, its
 * StatusHistory row and {@link OccurrenceStatusChanged} are written here, in the caller's
 * transaction, through the one occurrence transition table.
 * <p>
 * <b>Assignment's to call, and only assignment's.</b> Scheduling does not know who is assigned, so
 * assignment decides which event applies, from its ACCEPTED lead as it is under its locks.
 * <p>
 * <b>Lock order.</b> The occurrence row is step (5) of assignment's lock order (assignment.yaml
 * CONCURRENCY): the caller takes its own locks first, normally this row too
 * ({@link AgreementService#lockForStaffing}), and the StatusHistory and AuditLog after this call.
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link com.homeservice.api.shared.market.MarketScope}
 * and never enters one.
 */
@Service
public class OccurrenceLeads {

	private final AgreementService agreements;

	private final OccurrenceTransitions transitions;

	private final SchedulingProperties properties;

	private final EntityManager entityManager;

	private final Clock clock;

	OccurrenceLeads(AgreementService agreements, OccurrenceTransitions transitions, SchedulingProperties properties,
			EntityManager entityManager, Clock clock) {
		this.agreements = agreements;
		this.transitions = transitions;
		this.properties = properties;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	/**
	 * Applies a lead event to an occurrence, under its row lock (taken here if the caller has not
	 * taken it), in the caller's transaction, and writes the change to the database at once.
	 * @param source where the change came from, for the history ({@code admin}, {@code provider-app})
	 * @param reason a reason code for the history, never free text
	 * @return the occurrence after the transition
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * rejects the event: no row from the current status, or an actor the row does not allow
	 * @throws org.springframework.transaction.IllegalTransactionStateException without a transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OccurrenceView apply(UUID occurrenceId, LeadEvent event, Actor actor, String source,
			@Nullable String reason) {
		OccurrenceEntity occurrence = this.agreements.occurrenceEntity(occurrenceId);
		this.entityManager.refresh(occurrence, LockModeType.PESSIMISTIC_WRITE);
		this.transitions.apply(occurrence, event.event(), actor, source, reason, null);
		this.entityManager.flush();
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

}
