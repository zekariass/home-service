package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.FulfilmentQueries;
import com.homeservice.api.fulfilment.persistence.GpsFixEntity;
import com.homeservice.api.fulfilment.persistence.GpsFixRepository;
import com.homeservice.api.fulfilment.persistence.NoAccessReportEntity;
import com.homeservice.api.fulfilment.persistence.VisitAlertEntity;
import com.homeservice.api.fulfilment.persistence.VisitAlertRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.VisitDayEvent;
import com.homeservice.api.scheduling.agreement.VisitDayFacts;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Staff's visit-day operations in Admin (fulfilment.yaml, the {@code /api/v1/admin/visits} and
 * {@code /api/v1/admin/visit-alerts} operations of P1.E1a; Design §6.5, §8.3, §9.1): the visit record,
 * an operations-verified check-in, the decision on a GPS check-in, the steps recorded for a provider,
 * a provider no-show, the exact GPS coordinates (audited), and the alerts. The web layer checks the
 * permissions; every change sends the visit's (or the alert's) {@code lockVersion}, and every change
 * is recorded in the market's AuditLog, which holds IDs and codes, never the staff note (kept on the
 * visit, where it can be erased).
 */
@Service
public class StaffVisitService {

	static final String SOURCE = "admin";

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final GpsFixRepository fixes;

	private final VisitAlertRepository alertRows;

	private final FulfilmentQueries queries;

	private final VisitTeams teams;

	private final VisitSteps steps;

	private final VisitAlerts alerts;

	private final NoAccessReports noAccess;

	private final VisitViews views;

	private final VisitSettings settings;

	private final AuditLog audit;

	private final Timers timers;

	private final EarningsService earnings;

	private final TransactionTemplate transaction;

	private final TransactionTemplate readOnly;

	StaffVisitService(VisitRepository visits, CheckInRepository checkIns, GpsFixRepository fixes,
			VisitAlertRepository alertRows, FulfilmentQueries queries, VisitTeams teams, VisitSteps steps,
			VisitAlerts alerts, NoAccessReports noAccess, VisitViews views, VisitSettings settings, AuditLog audit,
			Timers timers, EarningsService earnings, PlatformTransactionManager transactionManager) {
		this.visits = visits;
		this.checkIns = checkIns;
		this.fixes = fixes;
		this.alertRows = alertRows;
		this.queries = queries;
		this.teams = teams;
		this.steps = steps;
		this.alerts = alerts;
		this.noAccess = noAccess;
		this.views = views;
		this.settings = settings;
		this.audit = audit;
		this.timers = timers;
		this.earnings = earnings;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * A visit record ({@code getAdminVisit}).
	 * @throws VisitNotFoundException if the occurrence has no visit record (no provider confirmed)
	 */
	public StaffVisitView get(UUID occurrenceId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> {
			VisitEntity visit = this.visits.findByOccurrenceId(occurrenceId)
				.orElseThrow(() -> new VisitNotFoundException(occurrenceId));
			return this.views.staff(visit, this.teams.team(occurrenceId));
		}));
	}

	/**
	 * An operations-verified check-in ({@code recordAdminVisitCheckIn}): method OPERATIONS, VERIFIED.
	 * @throws InvalidFulfilmentInputException for helpers not on the visit, or an arrival before the
	 * window opened or in the future
	 */
	public StaffVisitView recordCheckIn(UUID occurrenceId, long lockVersion, Instant arrivedAt,
			StaffConfirmationChannel channel, Set<UUID> presentHelpers, String note, UUID staffUserId) {
		write(occurrenceId, () -> {
			VisitEntity visit = this.steps.lockVisit(occurrenceId, lockVersion);
			OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
			VisitTeams.Team team = this.teams.team(occurrenceId);
			VisitSteps.requireHelpers(presentHelpers, team, "/presentHelperAssignmentIds");
			Instant now = this.steps.now();
			if ((occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
					&& occurrence.status() != OccurrenceStatus.EN_ROUTE)
					|| this.checkIns.findByVisitId(visit.id()).isPresent()) {
				throw new FulfilmentStateConflictException("check-in from " + occurrence.status());
			}
			VisitSettings.Windows windows = this.settings.windows(occurrence);
			if (!windows.checkInOpen(now)) {
				throw new CheckInWindowException();
			}
			if (arrivedAt.isBefore(windows.checkInOpensAt()) || arrivedAt.isAfter(now)) {
				throw new InvalidFulfilmentInputException("/arrivedAt", "arrived_at_out_of_range");
			}
			Actor actor = staff(staffUserId);
			UUID noteId = this.queries.addNote(visit.id(), "check-in-recorded", staffUserId, note, now);
			CheckInEntity checkIn = this.steps.acceptCheckIn(visit, CheckInEntity.byOperations(visit.id(), staffUserId,
					channel, arrivedAt, windows.late(arrivedAt), note), team, presentHelpers, null, actor, SOURCE, now);
			audit(actor, "fulfilment.check-in-recorded", visit, details("checkInId", checkIn.id(), "confirmedThrough",
					channel.name(), "noteId", noteId));
		});
		return get(occurrenceId);
	}

	/**
	 * Verifies or rejects a GPS check-in ({@code decideAdminCheckInVerification}). A rejection while the
	 * occurrence is ARRIVED or IN_PROGRESS moves it to MISSED (Q2, Q5); after COMPLETED only the
	 * rejection is recorded. Either brings the fix's coordinate purge forward.
	 */
	public StaffVisitView decideCheckIn(UUID occurrenceId, long lockVersion, boolean verify, String note,
			UUID staffUserId) {
		write(occurrenceId, () -> {
			Instant now = this.steps.now();
			FulfilmentProperties.Market market = this.settings.current();
			Instant purgeAt = now.plus(market.gpsLocationRetention());
			// (0) the fix's purge timer, before any row lock: which fix it is is read by ID only, without
			// loading the rows, and checked again under the visit's lock.
			Optional<UUID> fixId = this.queries.checkInGpsFixOf(occurrenceId);
			fixId.ifPresent(id -> bringPurgeForward(id, purgeAt));
			// (V), (5), then the visit's rows, each read under the visit's lock.
			VisitEntity visit = this.steps.lockVisit(occurrenceId, lockVersion);
			OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
			CheckInEntity checkIn = this.checkIns.findByVisitId(visit.id())
				.orElseThrow(() -> new FulfilmentStateConflictException("no check-in"));
			if (!Objects.equals(checkIn.getGpsFixId(), fixId.orElse(null))) {
				throw new OptimisticLockingFailureException("Visit " + occurrenceId + " check-in changed");
			}
			Actor actor = staff(staffUserId);
			Supplier<?> decided;
			try {
				decided = this.steps.decideLater(checkIn,
						verify ? CheckInVerificationLifecycle.Event.VERIFY : CheckInVerificationLifecycle.Event.REJECT,
						actor, staffUserId, note, SOURCE, now);
			}
			catch (TransitionRejectedException ex) {
				throw new FulfilmentStateConflictException("verification " + checkIn.getVerification());
			}
			fixId.flatMap(this.fixes::findById).ifPresent(fix -> fix.retainUntil(purgeAt));
			Runnable resolved = this.alerts.resolveBySystemLater(visit, VisitAlertKind.CHECK_IN_NEEDS_VERIFICATION,
					verify ? VisitAlertOutcome.CHECK_IN_VERIFIED : VisitAlertOutcome.CHECK_IN_REJECTED, SOURCE, now);
			this.steps.bump(visit);
			UUID noteId = this.queries.addNote(visit.id(), "check-in-decided", staffUserId, note, now);
			if (!verify && (occurrence.status() == OccurrenceStatus.ARRIVED
					|| occurrence.status() == OccurrenceStatus.IN_PROGRESS)) {
				this.steps.apply(occurrenceId, VisitDayEvent.REJECT_CHECK_IN, actor, VisitDayFacts.NONE, SOURCE,
						"check-in-rejected");
			}
			if (verify) {
				// (L) the ledger's earning rows: a verified check-in no longer holds the visit's earnings
				// (VisitEarnings); one still before its availableAt is released by its timer then.
				this.earnings.releaseRecordHold(VisitEarnings.checkInReference(checkIn.id()), actor, SOURCE);
			}
			// StatusHistory and the AuditLog last.
			resolved.run();
			decided.get();
			audit(actor, verify ? "fulfilment.check-in-verified" : "fulfilment.check-in-rejected", visit,
					details("checkInId", checkIn.id(), "noteId", noteId));
		});
		return get(occurrenceId);
	}

	/**
	 * Confirms or rejects the visit's PENDING no-access report ({@code decideAdminNoAccessReport}; Q8).
	 * CONFIRM moves the occurrence to NO_ACCESS and raises NO_ACCESS_CHARGE_UNDECIDED, for finance to
	 * review the charge: the providers' shares are recorded once, after this decision commits, and
	 * the customer is not charged again, as the visit's invoice already covers it (D7;
	 * {@link LateCancellations#recordNoAccess}).
	 * REJECT changes nothing else, so the lead can still check in or report again. Either resolves the
	 * NO_ACCESS_REPORTED alert and brings the report's GPS purge forward (step 0, as a check-in
	 * decision).
	 * @throws FulfilmentStateConflictException without a PENDING report, or when the occurrence is no
	 * longer PROVIDER_CONFIRMED or EN_ROUTE
	 */
	public StaffVisitView decideNoAccess(UUID occurrenceId, long lockVersion, NoAccessDecision decision, String note,
			UUID staffUserId) {
		write(occurrenceId, () -> {
			Instant now = this.steps.now();
			Instant purgeAt = now.plus(this.settings.current().gpsLocationRetention());
			// (0) the report's fix's purge timer, read by ID only and checked again under the lock.
			Optional<UUID> fixId = this.queries.pendingNoAccessGpsFixOf(occurrenceId);
			fixId.ifPresent(id -> bringPurgeForward(id, purgeAt));
			// (V), (5), then the visit's rows.
			VisitEntity visit = this.steps.lockVisit(occurrenceId, lockVersion);
			OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
			if (occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
					&& occurrence.status() != OccurrenceStatus.EN_ROUTE) {
				throw new FulfilmentStateConflictException("no-access decision from " + occurrence.status());
			}
			NoAccessReportEntity report = this.noAccess.pending(visit)
				.orElseThrow(() -> new FulfilmentStateConflictException("no pending no-access report"));
			if (!Objects.equals(report.getGpsFixId(), fixId.orElse(null))) {
				throw new OptimisticLockingFailureException("Visit " + occurrenceId + " no-access report changed");
			}
			Actor actor = staff(staffUserId);
			Runnable decided;
			try {
				decided = this.noAccess.decideLater(visit, report, decision, actor, staffUserId, SOURCE, now);
			}
			catch (TransitionRejectedException ex) {
				throw new FulfilmentStateConflictException("no-access report " + report.getStatus());
			}
			fixId.flatMap(this.fixes::findById).ifPresent(fix -> fix.retainUntil(purgeAt));
			this.steps.bump(visit);
			UUID noteId = this.queries.addNote(visit.id(), "no-access-decided", staffUserId, note, now);
			if (decision == NoAccessDecision.CONFIRM) {
				this.steps.apply(occurrenceId, VisitDayEvent.CONFIRM_NO_ACCESS, actor,
						new VisitDayFacts(false, false, true), SOURCE, "no-access-confirmed");
			}
			// StatusHistory and the AuditLog last.
			decided.run();
			audit(actor,
					(decision == NoAccessDecision.CONFIRM) ? "fulfilment.no-access-confirmed"
							: "fulfilment.no-access-rejected",
					visit, details("reportId", report.id(), "noteId", noteId));
		});
		return get(occurrenceId);
	}

	/**
	 * A step recorded for the provider ({@code recordAdminVisitProgress}). A check-in is recorded with
	 * {@link #recordCheckIn}, never here. Completion recorded by staff has no photos.
	 * @throws InvalidFulfilmentInputException for an {@code occurredAt} in the future or before the
	 * previous step
	 */
	public StaffVisitView recordProgress(UUID occurrenceId, long lockVersion, StaffProgressEvent event,
			Instant occurredAt, String note, UUID staffUserId) {
		write(occurrenceId, () -> {
			VisitEntity visit = this.steps.lockVisit(occurrenceId, lockVersion);
			OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
			Instant now = this.steps.now();
			Actor actor = staff(staffUserId);
			OccurrenceStatus expected = switch (event) {
				case DEPART -> OccurrenceStatus.PROVIDER_CONFIRMED;
				case UNDO_DEPART -> OccurrenceStatus.EN_ROUTE;
				case START -> OccurrenceStatus.ARRIVED;
				case COMPLETE -> OccurrenceStatus.IN_PROGRESS;
			};
			if (occurrence.status() != expected) {
				throw new FulfilmentStateConflictException(event + " from " + occurrence.status());
			}
			if (event == StaffProgressEvent.DEPART && !this.settings.windows(occurrence).enRouteOpen(now)) {
				throw new CheckInWindowException();
			}
			Instant previous = switch (event) {
				case DEPART -> visit.getCreatedAt();
				case UNDO_DEPART -> visit.getDepartedAt();
				case START -> this.checkIns.findByVisitId(visit.id()).map(CheckInEntity::getCheckedInAt).orElse(null);
				case COMPLETE -> visit.getStartedAt();
			};
			if (occurredAt.isAfter(now)) {
				throw new InvalidFulfilmentInputException("/occurredAt", "occurred_at_in_future");
			}
			if (previous != null && occurredAt.isBefore(previous)) {
				throw new InvalidFulfilmentInputException("/occurredAt", "occurred_at_before_previous_step");
			}
			VisitDayEvent visitDay = switch (event) {
				case DEPART -> {
					visit.depart(occurredAt, null, staffUserId);
					yield VisitDayEvent.DEPART;
				}
				case UNDO_DEPART -> {
					visit.undoDeparture();
					yield VisitDayEvent.UNDO_DEPART;
				}
				case START -> {
					visit.start(occurredAt, null, staffUserId);
					yield VisitDayEvent.START;
				}
				case COMPLETE -> {
					visit.complete(occurredAt, null, staffUserId, null);
					yield VisitDayEvent.COMPLETE;
				}
			};
			this.steps.bump(visit);
			UUID noteId = this.queries.addNote(visit.id(), "progress-recorded", staffUserId, note, now);
			this.steps.apply(occurrenceId, visitDay, actor, new VisitDayFacts(true, true), SOURCE, null);
			audit(actor, "fulfilment.progress-recorded", visit, details("event", event.name(), "noteId", noteId));
		});
		return get(occurrenceId);
	}

	/**
	 * A provider no-show ({@code markAdminVisitMissed}): PROVIDER_CONFIRMED or EN_ROUTE to MISSED, once
	 * {@code lateCheckInAlertMinutes} after the start have passed (Q2: never automatically), and only
	 * while no no-access report is PENDING (staff decide it first).
	 */
	public StaffVisitView markMissed(UUID occurrenceId, long lockVersion, String note, UUID staffUserId) {
		write(occurrenceId, () -> {
			VisitEntity visit = this.steps.lockVisit(occurrenceId, lockVersion);
			OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
			Instant now = this.steps.now();
			if ((occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
					&& occurrence.status() != OccurrenceStatus.EN_ROUTE)
					|| this.checkIns.findByVisitId(visit.id()).isPresent()) {
				throw new FulfilmentStateConflictException("mark missed from " + occurrence.status());
			}
			if (!this.settings.windows(occurrence).missedOpen(now)) {
				throw new CheckInWindowException();
			}
			// A PENDING no-access report is decided first: MISSED would leave it PENDING for good (no
			// decision is possible from MISSED), and the two outcomes differ for the customer.
			if (this.noAccess.pending(visit).isPresent()) {
				throw new FulfilmentStateConflictException("a no-access report is pending");
			}
			Actor actor = staff(staffUserId);
			this.steps.bump(visit);
			Runnable late = this.alerts.resolveBySystemLater(visit, VisitAlertKind.LATE_CHECK_IN,
					VisitAlertOutcome.MARKED_MISSED, SOURCE, now);
			UUID noteId = this.queries.addNote(visit.id(), "marked-missed", staffUserId, note, now);
			this.steps.apply(occurrenceId, VisitDayEvent.MARK_MISSED, actor, new VisitDayFacts(true, false), SOURCE,
					"provider-no-show");
			late.run();
			audit(actor, "fulfilment.visit-marked-missed", visit, details("noteId", noteId));
		});
		return get(occurrenceId);
	}

	/**
	 * The exact coordinates of the visit's GPS fixes still kept ({@code listAdminVisitGpsFixes}),
	 * recorded in the AuditLog as an access naming the fixes returned (never the coordinates).
	 */
	public List<GpsFixView> gpsFixes(UUID occurrenceId, UUID staffUserId) {
		return Objects.requireNonNull(this.transaction.execute(status -> {
			VisitEntity visit = this.visits.findByOccurrenceId(occurrenceId)
				.orElseThrow(() -> new VisitNotFoundException(occurrenceId));
			Optional<CheckInEntity> checkIn = this.checkIns.findByVisitId(visit.id());
			List<GpsFixView> kept = this.fixes.findByVisitIdOrderByReceivedAtAscIdAsc(visit.id())
				.stream()
				.filter(GpsFixEntity::coordinatesKept)
				.map(fix -> new GpsFixView(fix.id(), occurrenceId, fix.getSource(),
						checkIn.filter(found -> fix.id().equals(found.getGpsFixId())).map(CheckInEntity::id).orElse(null), Objects.requireNonNull(fix.getLatitude()),
						Objects.requireNonNull(fix.getLongitude()), fix.getReceivedAt(), fix.getAccuracyMeters(),
						fix.getFixedAt(), fix.getDistanceMeters(), fix.getRetainedUntil()))
				.toList();
			audit(staff(staffUserId), "fulfilment.gps-fixes-read", visit,
					details("fixIds", kept.stream().map(fix -> fix.fixId().toString()).toList(), "granted", true));
			return kept;
		}));
	}

	/** Records a refused read of exact coordinates (fulfilment.yaml: every call, granted or refused). */
	public void recordRefusedGpsFixRead(UUID occurrenceId, UUID staffUserId) {
		this.transaction.executeWithoutResult(status -> this.audit.append(new AuditRecord(staff(staffUserId),
				"fulfilment.gps-fixes-read", FulfilmentRecords.VISIT, occurrenceId.toString(), MarketScope.require(),
				details("fixIds", List.of(), "granted", false))));
	}

	/** OPEN to ACKNOWLEDGED ({@code acknowledgeAdminVisitAlert}). */
	public VisitAlertView acknowledgeAlert(UUID alertId, long lockVersion, UUID staffUserId) {
		return Objects.requireNonNull(VisitSteps.concurrent(() -> this.transaction.execute(status -> {
			VisitAlertEntity alert = lockAlert(alertId, lockVersion);
			try {
				this.alerts.acknowledge(alert, staff(staffUserId), staffUserId, SOURCE, this.steps.now());
			}
			catch (TransitionRejectedException ex) {
				throw new FulfilmentStateConflictException("acknowledge " + alert.getStatus());
			}
			return VisitViews.alert(this.alertRows.findById(alertId).orElseThrow());
		})));
	}

	/**
	 * OPEN or ACKNOWLEDGED to RESOLVED with the staff user's outcome ({@code resolveAdminVisitAlert}).
	 * @param manageVisits whether the caller holds {@code fulfilment.manage-visits}
	 * @param decideNoAccess whether the caller holds {@code fulfilment.decide-no-access}
	 * @throws AccessNotPermittedException without the permission the alert's kind needs
	 * @throws InvalidFulfilmentInputException for an outcome the kind does not allow, or OTHER without
	 * a note
	 */
	public VisitAlertView resolveAlert(UUID alertId, long lockVersion, VisitAlertOutcome outcome,
			@Nullable String note, boolean manageVisits, boolean decideNoAccess, UUID staffUserId) {
		VisitAlertView resolved = Objects.requireNonNull(VisitSteps.concurrent(() -> this.transaction.execute(status -> {
			VisitAlertEntity alert = this.alertRows.lockById(alertId)
				.orElseThrow(() -> new VisitAlertNotFoundException(alertId));
			boolean financeKind = alert.getKind() == VisitAlertKind.NO_ACCESS_CHARGE_UNDECIDED;
			if (financeKind ? !decideNoAccess : !manageVisits) {
				throw new AccessNotPermittedException();
			}
			// Q1 placeholder: the staff user who confirmed the no-access is not also its finance reviewer.
			if (financeKind && outcome == VisitAlertOutcome.FINANCE_REVIEWED
					&& this.noAccess.confirmedBy(alert.getVisitId()).filter(staffUserId::equals).isPresent()) {
				throw new AccessNotPermittedException();
			}
			VisitSteps.requireVersion(alert.getVersion(), lockVersion, "Visit alert " + alertId);
			if (alert.getStatus() == VisitAlertStatus.RESOLVED) {
				throw new FulfilmentStateConflictException("alert resolved");
			}
			if (!outcome.allowedForStaff(alert.getKind())) {
				throw new InvalidFulfilmentInputException("/outcome", "outcome_not_allowed");
			}
			if (outcome == VisitAlertOutcome.OTHER && (note == null || note.isBlank())) {
				throw new InvalidFulfilmentInputException("/note", "note_required");
			}
			Actor actor = staff(staffUserId);
			Instant now = this.steps.now();
			this.alerts.resolve(alert, outcome, actor, staffUserId, note, SOURCE, now);
			this.audit.append(new AuditRecord(actor, "fulfilment.alert-resolved", FulfilmentRecords.ALERT,
					alert.id().toString(), MarketScope.require(),
					details("occurrenceId", alert.getOccurrenceId(), "kind", alert.getKind().name(), "outcome",
							outcome.name())));
			return VisitViews.alert(this.alertRows.findById(alertId).orElseThrow());
		})));
		return resolved;
	}

	// ---- Helpers ----

	private VisitAlertEntity lockAlert(UUID alertId, long lockVersion) {
		VisitAlertEntity alert = this.alertRows.lockById(alertId)
			.orElseThrow(() -> new VisitAlertNotFoundException(alertId));
		VisitSteps.requireVersion(alert.getVersion(), lockVersion, "Visit alert " + alertId);
		return alert;
	}

	/**
	 * Step (0): moves the fix's purge timer to {@code purgeAt} when that is earlier (never later). The
	 * timer is cancelled first and only a cancelled (or dead) one is rescheduled: a timer that fired
	 * meanwhile has erased the coordinates already, and is left alone (rescheduling a fired timer
	 * would fail the transaction).
	 */
	private void bringPurgeForward(UUID fixId, Instant purgeAt) {
		for (Timer timer : this.timers.findByTarget(TimerTarget.of(FulfilmentRecords.GPS_FIX, fixId))) {
			if (!timer.action().equals(VisitRecords.GPS_FIX_PURGE_ACTION) || !purgeAt.isBefore(timer.dueAt())) {
				continue;
			}
			if (timer.status() == TimerStatus.DEAD || this.timers.cancel(timer.id())) {
				this.timers.reschedule(timer.id(), purgeAt);
			}
		}
	}

	private void write(UUID occurrenceId, Runnable work) {
		VisitSteps.concurrent(() -> this.transaction.execute(status -> {
			work.run();
			return occurrenceId;
		}));
	}

	private void audit(Actor actor, String action, VisitEntity visit, Map<String, ?> details) {
		this.audit.append(new AuditRecord(actor, action, FulfilmentRecords.VISIT, visit.getOccurrenceId().toString(),
				MarketScope.require(), details));
	}

	private static Map<String, Object> details(Object... pairs) {
		Map<String, Object> details = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			details.put((String) pairs[i], (pairs[i + 1] instanceof UUID id) ? id.toString() : pairs[i + 1]);
		}
		return details;
	}

	private static Actor staff(UUID staffUserId) {
		return Actor.staff(staffUserId.toString());
	}

}
