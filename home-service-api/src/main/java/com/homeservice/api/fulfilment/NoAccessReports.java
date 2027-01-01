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
import com.homeservice.api.fulfilment.persistence.NoAccessReportEntity;
import com.homeservice.api.fulfilment.persistence.NoAccessReportRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * No-access reports ({@link NoAccessReportLifecycle}), in the caller's transaction, which holds the
 * visit's row lock. As {@link VisitAlerts}, the "later" methods change their rows at once and return
 * the StatusHistory entries, for the caller to write last.
 */
@Component
class NoAccessReports {

	private final NoAccessReportRepository reports;

	private final VisitAlerts alerts;

	private final StatusHistory history;

	NoAccessReports(NoAccessReportRepository reports, VisitAlerts alerts, StatusHistory history) {
		this.reports = reports;
		this.alerts = alerts;
		this.history = history;
	}

	/** The visit's PENDING report, if any. */
	@Transactional(propagation = Propagation.MANDATORY)
	Optional<NoAccessReportEntity> pending(VisitEntity visit) {
		return this.reports.findFirstByVisitIdAndStatusOrderByReportedAtDesc(visit.id(), NoAccessReportStatus.PENDING);
	}

	/**
	 * Stores the lead's PENDING report and raises NO_ACCESS_REPORTED; the returned entry writes both
	 * histories (the alert's, then the report's first).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Runnable reportLater(VisitEntity visit, UUID providerId, NoAccessReason reason, @Nullable Instant recordedAt,
			@Nullable UUID gpsFixId, @Nullable String note, Actor actor, String source, Instant now) {
		NoAccessReportEntity saved = this.reports
			.saveAndFlush(new NoAccessReportEntity(visit.id(), providerId, reason, now, recordedAt, gpsFixId, note));
		Runnable raised = this.alerts.raiseLater(visit, VisitAlertKind.NO_ACCESS_REPORTED, source, now);
		return () -> {
			raised.run();
			this.history.recordTransition(StatusChange.created(FulfilmentRecords.NO_ACCESS_REPORT, saved.id(),
					MarketScope.require(), NoAccessReportStatus.PENDING, "REPORT", actor, source, reason.name(), now));
		};
	}

	/**
	 * The system withdraws the visit's PENDING report, if there is one, and resolves its
	 * NO_ACCESS_REPORTED alert as NO_ACCESS_WITHDRAWN: the lead checked in after all, was released or
	 * replaced, or the occurrence ended otherwise. The returned entry writes the histories.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Runnable withdrawLater(VisitEntity visit, String source, Instant now) {
		Optional<NoAccessReportEntity> pending = pending(visit);
		if (pending.isEmpty()) {
			return () -> {
			};
		}
		return withdrawLater(visit, pending.get(), VisitAlerts.SYSTEM, source, now).runnable();
	}

	/**
	 * Withdraws this report through the table, as {@code actor} (the system; the transition table
	 * test passes others).
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table refuses it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Later withdrawLater(VisitEntity visit, NoAccessReportEntity report, Actor actor, String source, Instant now) {
		TransitionResult<NoAccessReportStatus, NoAccessReportLifecycle.Event> result = NoAccessReportLifecycle.TABLE
			.apply(report.getStatus(), NoAccessReportLifecycle.Event.WITHDRAW, actor,
					NoAccessReportLifecycle.Context.NONE);
		report.withdraw(result.to());
		this.reports.flush();
		Runnable resolved = this.alerts.resolveBySystemLater(visit, VisitAlertKind.NO_ACCESS_REPORTED,
				VisitAlertOutcome.NO_ACCESS_WITHDRAWN, source, now);
		return new Later(result, () -> {
			resolved.run();
			this.history.recordTransition(FulfilmentRecords.NO_ACCESS_REPORT, report.id(), MarketScope.require(),
					result, source, null, now);
		});
	}

	/** A transition applied to the report's row, and the history entries still to write. */
	record Later(TransitionResult<NoAccessReportStatus, NoAccessReportLifecycle.Event> result, Runnable runnable) {
	}

	/**
	 * Applies staff's decision to the PENDING report and resolves its NO_ACCESS_REPORTED alert as
	 * NO_ACCESS_CONFIRMED or NO_ACCESS_REJECTED; a confirmation also raises NO_ACCESS_CHARGE_UNDECIDED,
	 * for finance to review the no-access charge (D7, Q8). The returned entry writes the histories.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table refuses it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Runnable decideLater(VisitEntity visit, NoAccessReportEntity report, NoAccessDecision decision, Actor actor,
			UUID staffUserId, String source, Instant now) {
		return decideLater(visit, report, (decision == NoAccessDecision.CONFIRM)
				? NoAccessReportLifecycle.Event.CONFIRM : NoAccessReportLifecycle.Event.REJECT, actor, staffUserId,
				source, now)
			.runnable();
	}

	/**
	 * As {@link #decideLater(VisitEntity, NoAccessReportEntity, NoAccessDecision, Actor, UUID, String, Instant)},
	 * by the table's event (CONFIRM or REJECT).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Later decideLater(VisitEntity visit, NoAccessReportEntity report, NoAccessReportLifecycle.Event event, Actor actor,
			UUID staffUserId, String source, Instant now) {
		if (event == NoAccessReportLifecycle.Event.WITHDRAW) {
			throw new IllegalArgumentException("not a decision");
		}
		NoAccessDecision decision = (event == NoAccessReportLifecycle.Event.CONFIRM) ? NoAccessDecision.CONFIRM
				: NoAccessDecision.REJECT;
		TransitionResult<NoAccessReportStatus, NoAccessReportLifecycle.Event> result = NoAccessReportLifecycle.TABLE
			.apply(report.getStatus(), event, actor, NoAccessReportLifecycle.Context.NONE);
		report.decide(result.to(), staffUserId, now);
		this.reports.flush();
		Runnable resolved = this.alerts.resolveBySystemLater(visit, VisitAlertKind.NO_ACCESS_REPORTED,
				(decision == NoAccessDecision.CONFIRM) ? VisitAlertOutcome.NO_ACCESS_CONFIRMED
						: VisitAlertOutcome.NO_ACCESS_REJECTED,
				source, now);
		Runnable raised = (decision == NoAccessDecision.CONFIRM)
				? this.alerts.raiseLater(visit, VisitAlertKind.NO_ACCESS_CHARGE_UNDECIDED, source, now) : () -> {
				};
		return new Later(result, () -> {
			resolved.run();
			raised.run();
			this.history.recordTransition(FulfilmentRecords.NO_ACCESS_REPORT, report.id(), MarketScope.require(),
					result, source, null, now);
		});
	}

	/** Who confirmed the visit's no-access, if it was confirmed. */
	@Transactional(propagation = Propagation.MANDATORY)
	Optional<UUID> confirmedBy(UUID visitId) {
		return this.reports.findFirstByVisitIdAndStatusOrderByReportedAtDesc(visitId, NoAccessReportStatus.CONFIRMED)
			.map(NoAccessReportEntity::getDecidedByStaffId);
	}

}
