package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.FulfilmentQueries;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceVisitDay;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.VisitDayEvent;
import com.homeservice.api.scheduling.agreement.VisitDayFacts;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * The steps every visit-day write shares, in the caller's transaction, in the lock order of the
 * fulfilment module (package documentation, "Lock order"): (V) the visit row, (5) scheduling's
 * occurrence row, then the visit's own rows, and StatusHistory and the AuditLog last.
 */
@Component
class VisitSteps {

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final FulfilmentQueries queries;

	private final AgreementService agreements;

	private final OccurrenceVisitDay visitDay;

	private final VisitAlerts alerts;

	private final NoAccessReports noAccess;

	private final StatusHistory history;

	private final EntityManager entityManager;

	private final Clock clock;

	VisitSteps(VisitRepository visits, CheckInRepository checkIns, FulfilmentQueries queries,
			AgreementService agreements, OccurrenceVisitDay visitDay, VisitAlerts alerts, NoAccessReports noAccess,
			StatusHistory history, EntityManager entityManager, Clock clock) {
		this.visits = visits;
		this.checkIns = checkIns;
		this.queries = queries;
		this.agreements = agreements;
		this.visitDay = visitDay;
		this.alerts = alerts;
		this.noAccess = noAccess;
		this.history = history;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	/**
	 * Step (V): the occurrence's visit record, locked and read again under the lock (refreshed, in
	 * case the persistence context read it earlier).
	 * @throws FulfilmentStateConflictException if the occurrence has no visit record (no provider was
	 * ever confirmed): the provider's steps, whose assignment was checked first
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	VisitEntity lockVisit(UUID occurrenceId) {
		return locked(occurrenceId).orElseThrow(() -> new FulfilmentStateConflictException("no visit record"));
	}

	/**
	 * As {@link #lockVisit}, for staff: also checks the staff user's {@code lockVersion} (409
	 * concurrent-change).
	 * @throws VisitNotFoundException if the occurrence has no visit record (the contract's 404)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	VisitEntity lockVisit(UUID occurrenceId, long lockVersion) {
		VisitEntity visit = locked(occurrenceId).orElseThrow(() -> new VisitNotFoundException(occurrenceId));
		requireVersion(visit.getVersion(), lockVersion, "Visit " + occurrenceId);
		return visit;
	}

	private Optional<VisitEntity> locked(UUID occurrenceId) {
		Optional<VisitEntity> visit = this.visits.lockByOccurrenceId(occurrenceId);
		visit.ifPresent(this.entityManager::refresh);
		return visit;
	}

	/** Step (5): the occurrence row, locked through scheduling and read again under the lock. */
	@Transactional(propagation = Propagation.MANDATORY)
	OccurrenceView lockOccurrence(UUID occurrenceId) {
		return this.agreements.lockForStaffing(occurrenceId);
	}

	/**
	 * Changes the visit's lockVersion with the transaction, whatever else changes. A forced pessimistic
	 * increment: the row is already locked (V), and Hibernate skips an optimistic increment on a row
	 * it holds with a stronger lock. Once per transaction; a field change may add one more.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void bump(VisitEntity visit) {
		this.entityManager.lock(visit, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
	}

	/**
	 * Applies a visit-day event to the occurrence through scheduling (step 5).
	 * @throws FulfilmentStateConflictException if the table refuses it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	OccurrenceView apply(UUID occurrenceId, VisitDayEvent event, Actor actor, VisitDayFacts facts, String source,
			@Nullable String reason) {
		try {
			return this.visitDay.apply(occurrenceId, event, actor, facts, source, reason);
		}
		catch (TransitionRejectedException ex) {
			throw new FulfilmentStateConflictException(event + " " + ex.reason());
		}
	}

	/**
	 * Accepts a check-in: stores it, records the lead and the helpers present, resolves a
	 * LATE_CHECK_IN alert (CHECKED_IN_LATE) and raises {@code raise} if given, moves the occurrence to
	 * ARRIVED, and only then writes the histories (the alerts', then the check-in's first entry). A
	 * PENDING no-access report is withdrawn (the lead got in after all). The
	 * caller holds the visit's and the occurrence's locks and checked that there is no check-in yet.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	CheckInEntity acceptCheckIn(VisitEntity visit, CheckInEntity checkIn, VisitTeams.Team team,
			Set<UUID> presentHelpers, @Nullable VisitAlertKind raise, Actor actor, String source, Instant now) {
		CheckInEntity saved = this.checkIns.saveAndFlush(checkIn);
		Set<UUID> present = new HashSet<>(presentHelpers);
		team.lead().ifPresent(lead -> present.add(lead.assignmentId()));
		this.queries.recordPresent(visit.id(), present, now);
		bump(visit);
		Runnable late = this.alerts.resolveBySystemLater(visit, VisitAlertKind.LATE_CHECK_IN,
				VisitAlertOutcome.CHECKED_IN_LATE, source, now);
		Runnable raised = (raise != null) ? this.alerts.raiseLater(visit, raise, source, now) : () -> {
		};
		// The lead got in after all: a PENDING no-access report is withdrawn (P1.E1b).
		Runnable withdrawn = this.noAccess.withdrawLater(visit, source, now);
		// The occurrence's row (locked at step 5) and its history, written by scheduling.
		apply(visit.getOccurrenceId(), VisitDayEvent.CHECK_IN, actor, new VisitDayFacts(true, true), source,
				saved.getMethod().name());
		late.run();
		raised.run();
		withdrawn.run();
		this.history.recordTransition(StatusChange.created(FulfilmentRecords.CHECK_IN, saved.id(),
				MarketScope.require(), saved.getVerification(), "CHECK_IN", actor, source, saved.getMethod().name(),
				now));
		return saved;
	}

	/**
	 * Applies VERIFY or REJECT to a check-in's verification through its table, stores the result and
	 * records it in the check-in's history. The caller holds the visit's lock.
	 * @throws TransitionRejectedException if the table rejects it (the check-in is not PENDING, or the
	 * actor is not staff)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event> decide(CheckInEntity checkIn,
			CheckInVerificationLifecycle.Event event, Actor actor, UUID staffUserId, String note, String source,
			Instant now) {
		TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event> result = decideLater(checkIn, event,
				actor, staffUserId, note, source, now).get();
		return result;
	}

	/**
	 * As {@link #decide}, keeping the history entry back: the returned supplier writes it (StatusHistory
	 * last) and returns the result. The table is applied, and its rejection thrown, here.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Supplier<TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event>> decideLater(
			CheckInEntity checkIn, CheckInVerificationLifecycle.Event event, Actor actor, UUID staffUserId, String note,
			String source, Instant now) {
		TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event> result = CheckInVerificationLifecycle.TABLE
			.apply(checkIn.getVerification(), event, actor, CheckInVerificationLifecycle.Context.NONE);
		checkIn.decide(result.to(), staffUserId, now, note);
		this.checkIns.flush();
		return () -> {
			this.history.recordTransition(FulfilmentRecords.CHECK_IN, checkIn.id(), MarketScope.require(), result,
					source, null, now);
			return result;
		};
	}

	/**
	 * The helpers listed as present, each an ACCEPTED HELPER assignment of the occurrence.
	 * @throws InvalidFulfilmentInputException naming each one that is not
	 */
	static void requireHelpers(Set<UUID> listed, VisitTeams.Team team, String pointer) {
		Set<UUID> helpers = team.helperAssignmentIds();
		var errors = listed.stream()
			.sorted()
			.filter(id -> !helpers.contains(id))
			.map(id -> new InvalidFulfilmentInputException.InputError(pointer, "helper_assignment_unknown"))
			.distinct()
			.toList();
		if (!errors.isEmpty()) {
			throw new InvalidFulfilmentInputException(errors);
		}
	}

	/**
	 * A device time (a claim) may not be in the future beyond the market's clock skew.
	 * @throws InvalidFulfilmentInputException otherwise
	 */
	static void requireNotFuture(@Nullable Instant at, Instant now, FulfilmentProperties.Market market,
			String pointer, String code) {
		if (at != null && at.isAfter(now.plus(market.gpsFixMaxClockSkew()))) {
			throw new InvalidFulfilmentInputException(pointer, code);
		}
	}

	static void requireVersion(long actual, long expected, String what) {
		if (actual != expected) {
			throw new OptimisticLockingFailureException(what + " was changed: version " + actual + ", not " + expected);
		}
	}

	/** Runs a write, answering a deadlock or a given-up lock wait as a concurrent change (409). */
	static <T> T concurrent(Supplier<@Nullable T> work) {
		try {
			return Objects.requireNonNull(work.get());
		}
		catch (PessimisticLockingFailureException ex) {
			throw new OptimisticLockingFailureException("Another request changed the visit at the same time", ex);
		}
	}

	Instant now() {
		return this.clock.instant();
	}

}
