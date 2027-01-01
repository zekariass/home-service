package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The visit record of an occurrence and its deadlines (fulfilment.yaml, VISIT-DAY TRANSITIONS and
 * LATE CHECK-IN).
 * <p>
 * A visit record is opened when the occurrence first reaches PROVIDER_CONFIRMED: it holds the
 * check-in code's seed and schedules the late check-in alert, one timer per occurrence
 * ({@code fulfilment.late-check-in:<occurrenceId>}), due {@code lateCheckInAlert} after the
 * occurrence's stored {@code startsAt}. The occurrence's start never changes (a reschedule makes a
 * new occurrence), so a repeated key always names the same due time.
 * <p>
 * Every method runs in the caller's transaction and market, and follows the module's lock order:
 * timers (step 0) before the visit row (V).
 */
@Component
class VisitRecords {

	/** The late check-in alert's timer action. */
	static final String LATE_CHECK_IN_ACTION = "fulfilment.late-check-in";

	/** The timer action that erases one GPS fix's coordinates at its {@code retainedUntil}. */
	static final String GPS_FIX_PURGE_ACTION = "fulfilment.gps-fix-purge";

	static final String SOURCE = "fulfilment";

	/** Where an occurrence's visit day is over without a visit: its alerts are resolved. */
	static final Set<OccurrenceStatus> CLOSED = EnumSet.of(OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED,
			OccurrenceStatus.CANCELLED);

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final AgreementService agreements;

	private final CheckInCodes codes;

	private final VisitSteps steps;

	private final VisitAlerts alerts;

	private final NoAccessReports noAccess;

	private final VisitTeams teams;

	private final VisitSettings settings;

	private final Timers timers;

	VisitRecords(VisitRepository visits, CheckInRepository checkIns, AgreementService agreements, CheckInCodes codes,
			VisitSteps steps, VisitAlerts alerts, NoAccessReports noAccess, VisitTeams teams, VisitSettings settings,
			Timers timers) {
		this.visits = visits;
		this.checkIns = checkIns;
		this.agreements = agreements;
		this.codes = codes;
		this.steps = steps;
		this.alerts = alerts;
		this.noAccess = noAccess;
		this.teams = teams;
		this.settings = settings;
		this.timers = timers;
	}

	/**
	 * Opens the occurrence's visit record, or bumps the one it has (a provider confirmed again after a
	 * replacement), and schedules its late check-in alert.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void open(UUID occurrenceId) {
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		// (0) the late check-in timer, before the visit row.
		Instant due = occurrence.startsAt().plus(this.settings.current().lateCheckInAlert());
		this.timers.schedule(TimerRequest.of(TimerTarget.of(FulfilmentRecords.VISIT, occurrenceId),
				LATE_CHECK_IN_ACTION, due).withIdempotencyKey(LATE_CHECK_IN_ACTION + ":" + occurrenceId));
		// (V)
		Optional<VisitEntity> existing = this.visits.lockByOccurrenceId(occurrenceId);
		if (existing.isPresent()) {
			this.steps.bump(existing.get());
			return;
		}
		this.visits.saveAndFlush(new VisitEntity(occurrenceId, occurrence.agreementId(), this.codes.newSeed()));
	}

	/**
	 * The occurrence was skipped, rescheduled or cancelled: the late check-in timer is cancelled
	 * (step 0), the visit's lockVersion changes and its open alerts are resolved as OCCURRENCE_CLOSED.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void close(UUID occurrenceId) {
		this.timers.cancel(TimerTarget.of(FulfilmentRecords.VISIT, occurrenceId), LATE_CHECK_IN_ACTION);
		this.visits.lockByOccurrenceId(occurrenceId).ifPresent(visit -> {
			this.steps.bump(visit);
			Instant now = this.steps.now();
			// A PENDING no-access report is withdrawn first, so its alert says why it ended.
			this.noAccess.withdrawLater(visit, SOURCE, now).run();
			this.alerts.resolveAllBySystem(visit, VisitAlertOutcome.OCCURRENCE_CLOSED, SOURCE, now);
		});
	}

	/**
	 * The occurrence or its team changed outside fulfilment: a cached visit is stale, and a PENDING
	 * no-access report of a provider who is no longer the lead (released or replaced) is withdrawn.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void touch(UUID occurrenceId) {
		this.visits.lockByOccurrenceId(occurrenceId).ifPresent(visit -> {
			this.steps.bump(visit);
			this.noAccess.pending(visit).ifPresent(report -> {
				boolean stillLead = this.teams.team(occurrenceId)
					.lead()
					.filter(lead -> lead.providerId().equals(report.getProviderId()))
					.isPresent();
				if (!stillLead) {
					this.noAccess.withdrawLater(visit, SOURCE, this.steps.now()).run();
				}
			});
		});
	}

	/**
	 * The late check-in timer fired: locks the visit (V), then raises LATE_CHECK_IN when nobody has
	 * checked in and the occurrence is still PROVIDER_CONFIRMED or EN_ROUTE. A check-in that came first
	 * holds the visit row, so it is seen here.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void lateCheckIn(UUID occurrenceId) {
		Optional<VisitEntity> locked = this.visits.lockByOccurrenceId(occurrenceId);
		if (locked.isEmpty()) {
			return;
		}
		VisitEntity visit = locked.get();
		OccurrenceStatus status = this.agreements.occurrence(occurrenceId).status();
		if (status != OccurrenceStatus.PROVIDER_CONFIRMED && status != OccurrenceStatus.EN_ROUTE) {
			return;
		}
		if (this.checkIns.findByVisitId(visit.id()).isPresent()) {
			return;
		}
		this.alerts.raise(visit, VisitAlertKind.LATE_CHECK_IN, SOURCE, this.steps.now());
	}

}
