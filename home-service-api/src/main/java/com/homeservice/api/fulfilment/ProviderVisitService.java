package com.homeservice.api.fulfilment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.MyJobView;
import com.homeservice.api.assignment.ProviderJobService;
import com.homeservice.api.fulfilment.FulfilmentIdempotency.Replay;
import com.homeservice.api.fulfilment.FulfilmentIdempotency.Run;
import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.FulfilmentQueries;
import com.homeservice.api.fulfilment.persistence.GpsFixEntity;
import com.homeservice.api.fulfilment.persistence.GpsFixRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.VisitDayEvent;
import com.homeservice.api.scheduling.agreement.VisitDayFacts;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The provider app's visit day (fulfilment.yaml, the {@code /api/v1/provider/visits} operations; Plan
 * P1.E1a; Design §6.5, §7.2): the visit as its assigned provider sees it, and the lead's departure,
 * check-in, start and completion, and the lead's no-access report (P1.E1b), each with an
 * Idempotency-Key (OFFLINE AND RETRIES).
 * <p>
 * <b>Who.</b> A provider sees a visit only while they hold an ACCEPTED assignment on its occurrence,
 * as LEAD or HELPER: any other occurrence is answered with 404 (and no attempt is counted for it).
 * Only the lead acts; a helper is answered with 403 {@code not-visit-lead}. Both are checked before
 * the request's body ({@link #requireLead}) and again inside the step's transaction, under the
 * occurrence's lock.
 * <p>
 * <b>Check-in</b> (CHECK-IN CODE, GPS FIXES), in the contract's order: the state (409
 * {@code fulfilment-state-conflict}), the window (409 {@code check-in-window}); for a code or QR
 * value, the visit's total cap (409 {@code check-in-code-disabled}), the visit's lock and the
 * provider's hourly limit (429); and only then the constant-time comparison. Only a comparison that
 * fails counts as a wrong attempt: it is committed, with the alerts it raises, and the request is
 * then answered with 422 {@code check-in-code-invalid}. A GPS check-in is accepted as
 * PENDING_VERIFICATION and raises CHECK_IN_NEEDS_VERIFICATION: GPS fixes can be faked, so a person
 * verifies every one (Q5). A visit whose recipient has no account has no code ({@link VisitRecipients},
 * Q19): code and QR check-in are 409 {@code check-in-code-disabled}. A code or QR check-in first takes
 * the provider's wrong-code lock (step P of the lock order), so the hourly limit across the
 * provider's visits holds under concurrent attempts.
 * <p>
 * <b>Only an ACTIVE provider acts.</b> OPEN-QUESTION (P1.C0-C, Q7,
 * https://github.com/zekariass/home-service/pull/50): assignment flags and escalates the accepted
 * work of a suspended or no longer eligible provider instead of releasing it, and leaves open
 * whether fulfilment refuses their check-in. Placeholder, the conservative one: a lead whose record
 * is not ACTIVE is refused every step (409 {@code fulfilment-state-conflict}) and offered none, and
 * operations record the visit instead.
 */
@Service
public class ProviderVisitService {

	static final String SOURCE = "provider-app";

	private static final Duration HOUR = Duration.ofHours(1);

	private final ProviderSelfService providers;

	private final ProviderDirectory directory;

	private final VisitRecipients recipients;

	private final AgreementService agreements;

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final GpsFixRepository fixes;

	private final FulfilmentQueries queries;

	private final VisitTeams teams;

	private final VisitSteps steps;

	private final VisitAlerts alerts;

	private final NoAccessReports noAccess;

	private final VisitViews views;

	private final VisitSettings settings;

	private final CheckInCodes codes;

	private final FulfilmentIdempotency idempotency;

	private final Timers timers;

	private final TransactionTemplate transaction;

	private final TransactionTemplate readOnly;

	private final ProviderJobService jobs;

	private final MarketService markets;

	ProviderVisitService(ProviderSelfService providers, ProviderDirectory directory, VisitRecipients recipients,
			AgreementService agreements, VisitRepository visits, CheckInRepository checkIns, GpsFixRepository fixes,
			FulfilmentQueries queries, VisitTeams teams, VisitSteps steps, VisitAlerts alerts, NoAccessReports noAccess,
			VisitViews views, VisitSettings settings, CheckInCodes codes, FulfilmentIdempotency idempotency,
			Timers timers, ProviderJobService jobs, MarketService markets, PlatformTransactionManager transactionManager) {
		this.providers = providers;
		this.jobs = jobs;
		this.markets = markets;
		this.directory = directory;
		this.recipients = recipients;
		this.agreements = agreements;
		this.visits = visits;
		this.checkIns = checkIns;
		this.fixes = fixes;
		this.queries = queries;
		this.teams = teams;
		this.steps = steps;
		this.alerts = alerts;
		this.noAccess = noAccess;
		this.views = views;
		this.settings = settings;
		this.codes = codes;
		this.idempotency = idempotency;
		this.timers = timers;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * The signed-in provider's visits of one local day ({@code listMyProviderVisits}), in each
	 * occurrence's own time zone, earliest first: those of their ACCEPTED assignments, as lead or
	 * helper, through assignment's published job list (which leaves out skipped, rescheduled and
	 * cancelled occurrences). A provider account without a provider record has none.
	 * @param date the local date; null for today in the market's time zone
	 */
	public List<ProviderVisitView> list(UUID accountId, @Nullable LocalDate date) {
		LocalDate day = (date != null) ? date
				: this.steps.now().atZone(this.markets.currentMarket().timeZone()).toLocalDate();
		List<MyJobView> accepted;
		try {
			accepted = this.jobs.jobs(accountId, day, day);
		}
		catch (ProviderNotFoundException ex) {
			return List.of();
		}
		List<ProviderVisitView> visits = new ArrayList<>();
		for (MyJobView job : accepted) {
			try {
				visits.add(get(accountId, job.occurrenceId()));
			}
			catch (VisitNotFoundException ex) {
				// Released between the two reads: no longer the provider's visit.
			}
		}
		return visits;
	}

	/**
	 * One of the signed-in provider's visits ({@code getMyProviderVisit}).
	 * @param accountId the signed-in provider's account
	 * @throws VisitNotFoundException unless the provider holds an ACCEPTED assignment on the occurrence
	 */
	public ProviderVisitView get(UUID accountId, UUID occurrenceId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> {
			UUID providerId = providerId(accountId, occurrenceId);
			VisitTeams.Member member = this.teams.team(occurrenceId)
				.of(providerId)
				.orElseThrow(() -> new VisitNotFoundException(occurrenceId));
			OccurrenceView occurrence = occurrence(occurrenceId);
			return this.views.provider(occurrence, this.visits.findByOccurrenceId(occurrenceId).orElse(null), member,
					active(providerId));
		}));
	}

	/**
	 * Checks the caller before anything else of a step: 404 unless the provider holds an ACCEPTED
	 * assignment on the occurrence, 403 {@code not-visit-lead} for a helper.
	 * @return the provider's record ID
	 */
	public UUID requireLead(UUID accountId, UUID occurrenceId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> {
			UUID providerId = providerId(accountId, occurrenceId);
			lead(this.teams.team(occurrenceId), providerId, occurrenceId);
			return providerId;
		}));
	}

	/** PROVIDER_CONFIRMED to EN_ROUTE ({@code departForMyVisit}). */
	public ProviderVisitView depart(UUID accountId, UUID occurrenceId, @Nullable Instant recordedAt, String key,
			String path) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(text(recordedAt));
		return act(accountId, occurrenceId, "departForMyVisit", key, path, fields, providerId -> {
			Step step = lockForStep(providerId, occurrenceId);
			Instant now = this.steps.now();
			VisitSteps.requireNotFuture(recordedAt, now, this.settings.current(), "/recordedAt", "recorded_at_in_future");
			requireStatus(step.occurrence(), OccurrenceStatus.PROVIDER_CONFIRMED);
			if (!this.settings.windows(step.occurrence()).enRouteOpen(now)) {
				throw new CheckInWindowException();
			}
			step.visit().depart(now, recordedAt, null);
			this.steps.bump(step.visit());
			this.steps.apply(occurrenceId, VisitDayEvent.DEPART, actor(providerId), new VisitDayFacts(true, false),
					SOURCE, null);
			return null;
		});
	}

	/** ARRIVED to IN_PROGRESS ({@code startMyVisit}). */
	public ProviderVisitView start(UUID accountId, UUID occurrenceId, @Nullable Instant recordedAt, String key,
			String path) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(text(recordedAt));
		return act(accountId, occurrenceId, "startMyVisit", key, path, fields, providerId -> {
			Step step = lockForStep(providerId, occurrenceId);
			Instant now = this.steps.now();
			VisitSteps.requireNotFuture(recordedAt, now, this.settings.current(), "/recordedAt", "recorded_at_in_future");
			requireStatus(step.occurrence(), OccurrenceStatus.ARRIVED);
			step.visit().start(now, recordedAt, null);
			this.steps.bump(step.visit());
			this.steps.apply(occurrenceId, VisitDayEvent.START, actor(providerId), VisitDayFacts.NONE, SOURCE, null);
			return null;
		});
	}

	/**
	 * IN_PROGRESS to COMPLETED ({@code completeMyVisit}). No service is configured for completion photos
	 * (Q9), so a visit has none and any {@code photoIds} is a 422.
	 */
	public ProviderVisitView complete(UUID accountId, UUID occurrenceId, List<UUID> photoIds,
			@Nullable String noteForCustomer, @Nullable Instant recordedAt, String key, String path) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(Integer.toString(photoIds.size()));
		photoIds.forEach(id -> fields.add(id.toString()));
		fields.add(noteForCustomer);
		fields.add(text(recordedAt));
		return act(accountId, occurrenceId, "completeMyVisit", key, path, fields, providerId -> {
			Step step = lockForStep(providerId, occurrenceId);
			Instant now = this.steps.now();
			VisitSteps.requireNotFuture(recordedAt, now, this.settings.current(), "/recordedAt", "recorded_at_in_future");
			requireStatus(step.occurrence(), OccurrenceStatus.IN_PROGRESS);
			if (!photoIds.isEmpty()) {
				throw new InvalidFulfilmentInputException("/photoIds/0", "completion_photo_unknown");
			}
			step.visit().complete(now, recordedAt, null, noteForCustomer);
			this.steps.bump(step.visit());
			this.steps.apply(occurrenceId, VisitDayEvent.COMPLETE, actor(providerId), new VisitDayFacts(false, true),
					SOURCE, null);
			return null;
		});
	}

	/**
	 * The lead cannot get in ({@code reportMyVisitNoAccess}; Q8): a PENDING report with an optional GPS
	 * fix, and a NO_ACCESS_REPORTED alert. The occurrence stays as it is until staff decide. Only while
	 * PROVIDER_CONFIRMED or EN_ROUTE without a check-in (409 {@code fulfilment-state-conflict}), from
	 * {@code noAccessReportAfter} after the start until the check-in window closes (409
	 * {@code check-in-window}), and while no other report is PENDING (409).
	 * @param note for operations: free text, never logged
	 */
	public ProviderVisitView reportNoAccess(UUID accountId, UUID occurrenceId, NoAccessReason reason,
			ProviderCheckIn.@Nullable GpsFix fix, @Nullable String note, @Nullable Instant recordedAt, String key,
			String path) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(reason.name());
		fields.add((fix != null) ? Double.toString(fix.latitude()) : null);
		fields.add((fix != null) ? Double.toString(fix.longitude()) : null);
		fields.add((fix != null) ? Double.toString(fix.accuracyMeters()) : null);
		fields.add((fix != null) ? fix.fixedAt().toString() : null);
		fields.add(note);
		fields.add(text(recordedAt));
		return act(accountId, occurrenceId, "reportMyVisitNoAccess", key, path, fields, providerId -> {
			Step step = lockForStep(providerId, occurrenceId);
			FulfilmentProperties.Market market = this.settings.current();
			Instant now = this.steps.now();
			VisitSteps.requireNotFuture(recordedAt, now, market, "/recordedAt", "recorded_at_in_future");
			OccurrenceView occurrence = step.occurrence();
			VisitEntity visit = step.visit();
			if ((occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
					&& occurrence.status() != OccurrenceStatus.EN_ROUTE)
					|| this.checkIns.findByVisitId(visit.id()).isPresent()) {
				throw new FulfilmentStateConflictException("no-access report from " + occurrence.status());
			}
			VisitSettings.Windows windows = this.settings.windows(occurrence);
			if (!windows.noAccessOpen(now)) {
				throw new CheckInWindowException();
			}
			if (this.noAccess.pending(visit).isPresent()) {
				throw new FulfilmentStateConflictException("a no-access report is pending");
			}
			UUID fixId = (fix != null) ? storeFix(visit, GpsFixSource.NO_ACCESS_REPORT, fix, windows, market, now).id()
					: null;
			this.steps.bump(visit);
			this.noAccess
				.reportLater(visit, providerId, reason, recordedAt, fixId, note, actor(providerId), SOURCE, now)
				.run();
			return null;
		});
	}

	/** PROVIDER_CONFIRMED or EN_ROUTE to ARRIVED ({@code checkInToMyVisit}). */
	public ProviderVisitView checkIn(UUID accountId, UUID occurrenceId, ProviderCheckIn input, String key, String path) {
		return act(accountId, occurrenceId, "checkInToMyVisit", key, path, fingerprinted(input),
				providerId -> checkInIn(providerId, occurrenceId, input));
	}

	// ---- The check-in, in its transaction ----

	/** @return null when accepted; a wrong code's refusal, to throw once its attempt is committed */
	private @Nullable RuntimeException checkInIn(UUID providerId, UUID occurrenceId, ProviderCheckIn input) {
		if (input.method() != CheckInMethod.GPS) {
			// (P) before (V): wrong attempts of one provider on all their visits count one at a time.
			this.queries.lockProviderCodeAttempts(providerId);
		}
		Step step = lockForStep(providerId, occurrenceId);
		FulfilmentProperties.Market market = this.settings.current();
		Instant now = this.steps.now();
		VisitSteps.requireHelpers(input.presentHelperAssignmentIds(), step.team(), "/presentHelperAssignmentIds");
		VisitSteps.requireNotFuture(input.recordedAt(), now, market, "/recordedAt", "recorded_at_in_future");
		OccurrenceView occurrence = step.occurrence();
		VisitEntity visit = step.visit();
		if ((occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
				&& occurrence.status() != OccurrenceStatus.EN_ROUTE)
				|| this.checkIns.findByVisitId(visit.id()).isPresent()) {
			throw new FulfilmentStateConflictException("check-in from " + occurrence.status());
		}
		VisitSettings.Windows windows = this.settings.windows(occurrence);
		if (!windows.checkInOpen(now)) {
			throw new CheckInWindowException();
		}
		Actor actor = actor(providerId);
		if (input.method() == CheckInMethod.GPS) {
			ProviderCheckIn.GpsFix fix = Objects.requireNonNull(input.fix());
			GpsFixEntity stored = storeFix(visit, GpsFixSource.CHECK_IN, fix, windows, market, now);
			this.steps.acceptCheckIn(visit, CheckInEntity.byGps(visit.id(), providerId,
					stored.id(), Objects.requireNonNull(input.reason()), now, input.recordedAt(), windows.late(now)),
					step.team(), input.presentHelperAssignmentIds(), VisitAlertKind.CHECK_IN_NEEDS_VERIFICATION, actor,
					SOURCE, now);
			return null;
		}
		if (visit.isCodeDisabled()
				|| this.recipients.codeRecipient(this.agreements.get(visit.getAgreementId())).isEmpty()) {
			throw new CheckInCodeDisabledException();
		}
		Instant lockedUntil = visit.getCodeLockedUntil();
		if (lockedUntil != null && lockedUntil.isAfter(now)) {
			throw new CheckInCodeLockedException(Duration.between(now, lockedUntil));
		}
		List<Instant> providerAttempts = this.queries.wrongAttemptsByProviderSince(providerId, now.minus(HOUR));
		if (providerAttempts.size() >= market.providerWrongCodeAttemptsPerHour()) {
			Instant oldest = providerAttempts.get(providerAttempts.size() - market.providerWrongCodeAttemptsPerHour());
			throw new CheckInCodeLockedException(Duration.between(now, oldest.plus(HOUR)));
		}
		String secret = Objects.requireNonNull(input.secret());
		byte[] seed = visit.codeSeed();
		boolean matches = (input.method() == CheckInMethod.CODE) ? this.codes.codeMatches(seed, secret)
				: this.codes.qrValueMatches(seed, secret);
		if (!matches) {
			wrongAttempt(visit, providerId, input.method(), market, providerAttempts.size() + 1, now);
			return new CheckInCodeInvalidException();
		}
		VisitAlertKind review = (visit.getWrongCodeAttempts() >= market.checkInCodeReviewAfterWrongAttempts())
				? VisitAlertKind.CHECK_IN_AFTER_WRONG_CODES : null;
		this.steps.acceptCheckIn(visit, CheckInEntity.byCode(visit.id(), input.method(), providerId, now,
				input.recordedAt(), windows.late(now)), step.team(), input.presentHelperAssignmentIds(), review, actor,
				SOURCE, now);
		return null;
	}

	/** Counts a failed comparison, and locks, disables and alerts as the limits say (CHECK-IN CODE). */
	private void wrongAttempt(VisitEntity visit, UUID providerId, CheckInMethod method,
			FulfilmentProperties.Market market, int providerAttemptsInHour, Instant now) {
		this.queries.recordWrongAttempt(visit.id(), providerId, method.name(), now);
		visit.countWrongAttempt();
		this.steps.bump(visit);
		int inLockPeriod = this.queries.wrongAttemptsOnVisitSince(visit.id(), now.minus(market.checkInCodeLock()));
		if (visit.getWrongCodeAttempts() >= market.checkInCodeMaxWrongAttemptsPerVisit()) {
			visit.disableCode();
			this.alerts.raise(visit, VisitAlertKind.CHECK_IN_CODE_DISABLED, SOURCE, now);
		}
		else if (inLockPeriod >= market.checkInCodeMaxWrongAttempts()) {
			visit.lockCodeUntil(now.plus(market.checkInCodeLock()));
			this.alerts.raise(visit, VisitAlertKind.CHECK_IN_CODE_LOCKED, SOURCE, now);
		}
		if (providerAttemptsInHour >= market.providerWrongCodeAttemptsPerHour()) {
			this.alerts.raise(visit, VisitAlertKind.PROVIDER_CODE_LIMIT_REACHED, SOURCE, now);
		}
	}

	/**
	 * Stores a GPS check-in's fix (GPS FIXES): its distance from the service address's map pin, the
	 * coordinates rounded to the market's decimal places, flagged {@code delayed} when old, and its
	 * purge timer at the latest retention date.
	 * @throws InvalidFulfilmentInputException {@code gps_fix_stale} for a fix taken before the check-in
	 * window opened, or after it arrived by more than the clock skew
	 */
	private GpsFixEntity storeFix(VisitEntity visit, GpsFixSource source, ProviderCheckIn.GpsFix fix,
			VisitSettings.Windows windows, FulfilmentProperties.Market market, Instant now) {
		if (fix.fixedAt().isBefore(windows.checkInOpensAt()) || fix.fixedAt().isAfter(now.plus(market.gpsFixMaxClockSkew()))) {
			throw new InvalidFulfilmentInputException("/location/fixedAt", "gps_fix_stale");
		}
		GeoPoint pin = this.agreements.serviceLocation(visit.getAgreementId())
			.orElseThrow(() -> new IllegalStateException("Agreement " + visit.getAgreementId() + " has no service location"))
			.pin();
		int distance = this.queries.distanceMeters(fix.latitude(), fix.longitude(), pin.latitude(), pin.longitude());
		int places = market.gpsCoordinateDecimalPlaces();
		boolean delayed = Duration.between(fix.fixedAt(), now).compareTo(market.gpsFixDelayedAfter()) > 0;
		GpsFixEntity stored = this.fixes.saveAndFlush(new GpsFixEntity(visit.id(), source,
				BigDecimal.valueOf(fix.latitude()).setScale(places, RoundingMode.HALF_UP),
				BigDecimal.valueOf(fix.longitude()).setScale(places, RoundingMode.HALF_UP), distance,
				(int) Math.ceil(fix.accuracyMeters()), fix.fixedAt(), now, delayed,
				now.plus(market.gpsLocationMaxRetention())));
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(FulfilmentRecords.GPS_FIX, stored.id()), VisitRecords.GPS_FIX_PURGE_ACTION,
					stored.getRetainedUntil())
			.withIdempotencyKey(VisitRecords.GPS_FIX_PURGE_ACTION + ":" + stored.id()));
		return stored;
	}

	// ---- Helpers ----

	/** A step's locked records: (V) the visit, (5) the occurrence, and the team read under them. */
	private record Step(VisitEntity visit, OccurrenceView occurrence, VisitTeams.Team team) {

	}

	private Step lockForStep(UUID providerId, UUID occurrenceId) {
		VisitEntity visit = this.steps.lockVisit(occurrenceId);
		OccurrenceView occurrence = this.steps.lockOccurrence(occurrenceId);
		VisitTeams.Team team = this.teams.team(occurrenceId);
		lead(team, providerId, occurrenceId);
		if (!active(providerId)) {
			throw new FulfilmentStateConflictException("provider not active");
		}
		return new Step(visit, occurrence, team);
	}

	/** Whether the provider's record is ACTIVE (Q7 placeholder: only an active provider acts). */
	private boolean active(UUID providerId) {
		return this.directory.find(providerId).filter(found -> found.status() == ProviderStatus.ACTIVE).isPresent();
	}

	/**
	 * Runs a step with its Idempotency-Key. The step returns null on success, or a refusal to throw
	 * once its transaction committed (a wrong code, whose attempt must count).
	 */
	private ProviderVisitView act(UUID accountId, UUID occurrenceId, String operation, String key, String path,
			List<@Nullable String> fields, Function<UUID, @Nullable RuntimeException> work) {
		UUID providerId = requireLead(accountId, occurrenceId);
		FulfilmentIdempotency.Start start = this.idempotency
			.start(new FulfilmentIdempotency.Request(providerId, operation, key, "POST", path, fields));
		if (start instanceof Replay replay) {
			FulfilmentRefusalReplayException refusal = replay.refusal();
			if (refusal != null) {
				throw refusal;
			}
			return get(accountId, occurrenceId);
		}
		Run run = (Run) start;
		try {
			Outcome outcome = VisitSteps.concurrent(() -> this.transaction.execute(status -> {
				RuntimeException refusal = work.apply(providerId);
				if (refusal == null) {
					this.idempotency.complete(run, 200, occurrenceId);
				}
				return new Outcome(refusal);
			}));
			if (outcome.refusal() != null) {
				throw outcome.refusal();
			}
		}
		catch (RuntimeException ex) {
			this.idempotency.settle(run, ex);
			throw ex;
		}
		return get(accountId, occurrenceId);
	}

	private record Outcome(@Nullable RuntimeException refusal) {

	}

	private UUID providerId(UUID accountId, UUID occurrenceId) {
		try {
			return this.providers.recordOf(accountId);
		}
		catch (ProviderNotFoundException ex) {
			throw new VisitNotFoundException(occurrenceId);
		}
	}

	private static VisitTeams.Member lead(VisitTeams.Team team, UUID providerId, UUID occurrenceId) {
		VisitTeams.Member member = team.of(providerId).orElseThrow(() -> new VisitNotFoundException(occurrenceId));
		if (member.role() != AssignmentRole.LEAD) {
			throw new NotVisitLeadException();
		}
		return member;
	}

	private OccurrenceView occurrence(UUID occurrenceId) {
		try {
			return this.agreements.occurrence(occurrenceId);
		}
		catch (OccurrenceNotFoundException ex) {
			throw new VisitNotFoundException(occurrenceId);
		}
	}

	private static void requireStatus(OccurrenceView occurrence, OccurrenceStatus status) {
		if (occurrence.status() != status) {
			throw new FulfilmentStateConflictException("expected " + status + ", is " + occurrence.status());
		}
	}

	private static Actor actor(UUID providerId) {
		return Actor.provider(providerId.toString());
	}

	private static @Nullable String text(@Nullable Instant at) {
		return (at != null) ? at.toString() : null;
	}

	/** The fields of a check-in its Idempotency-Key's fingerprint covers (an HMAC: never stored as is). */
	private static List<@Nullable String> fingerprinted(ProviderCheckIn input) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(input.method().name());
		fields.add(input.secret());
		ProviderCheckIn.GpsFix fix = input.fix();
		fields.add((fix != null) ? Double.toString(fix.latitude()) : null);
		fields.add((fix != null) ? Double.toString(fix.longitude()) : null);
		fields.add((fix != null) ? Double.toString(fix.accuracyMeters()) : null);
		fields.add((fix != null) ? fix.fixedAt().toString() : null);
		fields.add((input.reason() != null) ? input.reason().name() : null);
		input.presentHelperAssignmentIds().stream().sorted().forEach(id -> fields.add(id.toString()));
		fields.add(text(input.recordedAt()));
		return fields;
	}

}
