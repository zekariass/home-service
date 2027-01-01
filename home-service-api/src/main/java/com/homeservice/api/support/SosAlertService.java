package com.homeservice.api.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.support.SosAlertLifecycle.Context;
import com.homeservice.api.support.SosAlertLifecycle.Event;
import com.homeservice.api.support.persistence.SosAlertEntity;
import com.homeservice.api.support.persistence.SosAlertRepository;

/**
 * Provider SOS alerts (support.yaml PROVIDER SOS; Design §12.3; Plan P1.G3: "An SOS appears on the
 * live board within seconds and can't be dismissed without a recorded outcome"). Works in the
 * caller's market scope.
 * <ul>
 * <li>A raise is NEVER REFUSED ({@link #raise}): a malformed fix, or a visit that is not one of the
 * provider's, is dropped; the provider's status is never read. At most one alert per provider
 * account is not RESOLVED (a partial unique index); a raise while one exists returns it.</li>
 * <li>The Admin live board polls {@link #list}; staff acknowledge and resolve alerts, and a
 * resolution needs an outcome ({@link SosAlertLifecycle}).</li>
 * <li>The location is kept rounded, shown only to staff with {@link SosPermissions#VIEW_ALERTS}, each
 * read recorded in the AuditLog at most once per staff user and alert per
 * {@value #LOCATION_READ_AUDIT_MINUTES} minutes, and deleted {@code locationRetention} after
 * RESOLVED (timer {@code support.sos-location-purge:<alertId>}). It is never logged, and never in
 * events, the status history, the audit log or a {@code toString}.</li>
 * <li>An alert still OPEN {@code escalateAfter} after the raise is flagged {@code escalated} (timer
 * {@code support.sos-escalation:<alertId>}, Q14); escalated alerts are listed first.</li>
 * </ul>
 * LOCK ORDER, in every transaction that changes an alert: the alert's row, its status history, the
 * location-read rows ({@code sos_location_reads}), the market's audit chain, then its timers. The
 * board's list takes no row lock on alerts: the location-read rows, then the audit chain.
 * <p>
 * OPEN-QUESTION (P1.G0-C, Q13; https://github.com/zekariass/home-service/pull/129): how on-call
 * responders are reached when nobody watches the board. The communications module has no staff
 * recipient yet, so nothing is sent: {@link SosAlertRaised} is published for support's own listener,
 * which calls {@code NotificationService.dispatch} once a staff recipient exists. Until then the live
 * board, the escalation flag and the Market Pack check ({@link SosRespondersPackCheck}) are the
 * safeguards. The provider is told nothing beyond the raise's answer.
 */
@Service
public class SosAlertService {

	/** The AuditLog action of a resolution, with its outcome. */
	public static final String RESOLVED_ACTION = "support.sos-alert.resolved";

	/** The AuditLog action of a read of an alert's coordinates. */
	public static final String LOCATION_READ_ACTION = "support.sos-location.read";

	/** An API limit (support.yaml, CONFIGURATION: {@code sosLocationAccessAuditMinutes}). */
	static final long LOCATION_READ_AUDIT_MINUTES = 60;

	/** An API limit (support.yaml, CONFIGURATION): how long the live board waits before it asks again. */
	public static final int POLL_AFTER_SECONDS = 5;

	static final String ESCALATE_ACTION = "support.sos-alert.escalate";

	static final String PURGE_LOCATION_ACTION = "support.sos-alert.purge-location";

	static final String PROVIDER_SOURCE = "provider-app";

	static final String STAFF_SOURCE = "admin-console";

	/** Attempts of a raise that meets a concurrent raise of the same provider on the unique index. */
	private static final int RAISE_ATTEMPTS = 3;

	private static final String RECORD_READ = """
			insert into sos_location_reads (alert_id, staff_user_id, market_id, audited_at)
			values (:alertId, :staffUserId, :marketId, :now)
			on conflict (alert_id, staff_user_id) do update set audited_at = excluded.audited_at
			where sos_location_reads.audited_at <= :threshold and sos_location_reads.market_id = :marketId
			returning alert_id""";

	private final SosAlertRepository alerts;

	private final StatusHistory history;

	private final AuditLog audit;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final ProviderSelfService providers;

	private final StaffingService staffing;

	private final MarketService markets;

	private final SosProperties properties;

	private final EntityManager entityManager;

	private final JdbcClient jdbc;

	private final TransactionTemplate transactions;

	private final Clock clock;

	SosAlertService(SosAlertRepository alerts, StatusHistory history, AuditLog audit, Timers timers,
			ApplicationEventPublisher events, ProviderSelfService providers, StaffingService staffing,
			MarketService markets, SosProperties properties, EntityManager entityManager, JdbcClient jdbc,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.alerts = alerts;
		this.history = history;
		this.audit = audit;
		this.timers = timers;
		this.events = events;
		this.providers = providers;
		this.staffing = staffing;
		this.markets = markets;
		this.properties = properties;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
		this.transactions = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	// The provider

	/**
	 * Raises an SOS alert for the signed-in provider account, or adds the fix to its alert that is not
	 * RESOLVED. Never refused: the fix is dropped when it is malformed or out of range, and the visit
	 * when it is not one of the provider's current visits (or cannot be checked); the provider's
	 * status is never read. Two raises at the same moment meet the unique index on the account's
	 * unresolved alert, and the loser reads the winner's alert in a new transaction. Must be called
	 * outside a transaction (it runs its own), in the provider token's market.
	 */
	public SosAlertView.Raised raise(UUID accountId, SosAlertView.@Nullable Fix fix, @Nullable UUID occurrenceId) {
		MarketScope.require();
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("A raise runs its own transactions");
		}
		Instant receivedAt = this.clock.instant();
		SosProperties.Settings settings = settingsOrDefaults();
		UUID providerId = providerRecord(accountId);
		UUID visit = (occurrenceId != null && providerId != null && isCurrentVisit(providerId, occurrenceId))
				? occurrenceId : null;
		Location location = location(fix, receivedAt, settings);
		for (int attempt = 1;; attempt++) {
			try {
				return Objects.requireNonNull(this.transactions
					.execute(status -> raiseOnce(accountId, providerId, visit, location, receivedAt, settings)));
			}
			catch (DataIntegrityViolationException lostRace) {
				// The other raise's alert holds the unique index: read it in a new transaction.
				if (attempt >= RAISE_ATTEMPTS) {
					throw lostRace;
				}
			}
		}
	}

	private SosAlertView.Raised raiseOnce(UUID accountId, @Nullable UUID providerId, @Nullable UUID visit,
			@Nullable Location location, Instant now, SosProperties.Settings settings) {
		UUID marketId = MarketScope.require();
		SosAlertEntity unresolved = this.alerts.findUnresolved(accountId).orElse(null);
		if (unresolved != null) {
			SosAlertEntity locked = lock(unresolved.id(), false);
			if (!SosAlertStatus.RESOLVED.name().equals(locked.getStatus())) {
				locked.raisedAgain(now);
				if (location != null) {
					locked.offerFix(location.latitude(), location.longitude(), location.accuracyMetres(),
							location.fixedAt(), now);
				}
				return new SosAlertView.Raised(mine(this.alerts.saveAndFlush(locked)), false);
			}
		}
		SosAlertEntity alert = new SosAlertEntity(accountId, providerId, visit, now);
		if (location != null) {
			alert.offerFix(location.latitude(), location.longitude(), location.accuracyMetres(), location.fixedAt(),
					now);
		}
		SosAlertEntity created = this.alerts.saveAndFlush(alert);
		this.history.recordTransition(StatusChange.created(SosAlertLifecycle.RECORD_TYPE, created.id(), marketId,
				SosAlertStatus.OPEN, SosAlertLifecycle.RAISED_EVENT, Actor.provider(accountId.toString()),
				PROVIDER_SOURCE, null, now));
		this.timers.schedule(new TimerRequest(target(created), ESCALATE_ACTION,
				created.getRaisedAt().plus(settings.escalateAfter()), Map.of(),
				"support.sos-escalation:" + created.id()));
		this.events.publishEvent(new SosAlertRaised(UuidV7.next(), marketId, created.id(), providerId));
		return new SosAlertView.Raised(mine(created), true);
	}

	/**
	 * One of the signed-in provider account's alerts, without the location, outcome, note or who
	 * handled it.
	 * @throws SafeguardingNotFoundException for any other alert
	 */
	@Transactional(readOnly = true)
	public SosAlertView.Mine mine(UUID accountId, UUID alertId) {
		MarketScope.require();
		SosAlertEntity found = load(alertId);
		if (!found.getProviderAccountId().equals(accountId)) {
			throw new SafeguardingNotFoundException();
		}
		return mine(found);
	}

	// Staff

	/**
	 * The market's alerts as the live board lists them (support.yaml listAdminSosAlerts): OPEN and
	 * ACKNOWLEDGED when {@code statuses} is empty. With {@code withLocation} (the caller holds
	 * {@link SosPermissions#VIEW_ALERTS}) each alert carries its location and note, and every alert
	 * shown with coordinates is recorded as read; otherwise neither, and nothing is recorded.
	 */
	@Transactional
	public SosAlertView.Page list(Actor staff, boolean withLocation, Collection<SosAlertStatus> statuses,
			@Nullable String cursor, int limit) {
		MarketScope.require();
		int offset = SafeguardingCursor.decode(cursor);
		List<String> codes = (statuses.isEmpty() ? List.of(SosAlertStatus.OPEN, SosAlertStatus.ACKNOWLEDGED) : statuses)
			.stream()
			.map(Enum::name)
			.distinct()
			.toList();
		List<SosAlertEntity> found = this.alerts.findBoard(codes, PageRequest.of(0, offset + limit + 1));
		List<SosAlertEntity> page = found.stream().skip(offset).limit(limit).toList();
		SosProperties.Settings settings = settings();
		if (withLocation) {
			recordLocationReads(staff, page);
		}
		return new SosAlertView.Page(page.stream().map(alert -> view(alert, withLocation, settings)).toList(),
				(found.size() > offset + limit) ? SafeguardingCursor.encode(offset + limit) : null);
	}

	/**
	 * OPEN to ACKNOWLEDGED: the caller takes the alert. The caller holds {@link SosPermissions#RESPOND}
	 * and {@link SosPermissions#VIEW_ALERTS} (checked by the web layer); the answer carries the
	 * location, recorded as read.
	 * @throws SosAlertStateConflictException 409, the alert is not OPEN
	 */
	@Transactional
	public SosAlertView acknowledge(Actor staff, UUID alertId, long lockVersion) {
		MarketScope.require();
		UUID staffId = staffId(staff);
		SosAlertEntity found = loadAt(alertId, lockVersion);
		TransitionResult<SosAlertStatus, Event> result = apply(found, Event.ACKNOWLEDGE, staff, new Context(true));
		Instant now = this.clock.instant();
		found.acknowledge(staffId, now);
		record(found, result, null, now);
		this.alerts.saveAndFlush(found);
		recordLocationReads(staff, List.of(found));
		return view(found, true, settings());
	}

	/**
	 * OPEN or ACKNOWLEDGED to RESOLVED, with the outcome: the only way an alert leaves the live board.
	 * Recorded in the AuditLog with the outcome (the note stays on the alert), and the location's
	 * deletion timer starts. The caller holds {@link SosPermissions#RESPOND} and
	 * {@link SosPermissions#VIEW_ALERTS} (checked by the web layer).
	 * @throws InvalidSafeguardingInputException 422 {@code /outcome required} without an outcome, or
	 * {@code /caseId case_not_found}
	 * @throws SosAlertStateConflictException 409, the alert is RESOLVED
	 */
	@Transactional
	public SosAlertView resolve(Actor staff, UUID alertId, long lockVersion, @Nullable SosOutcome outcome,
			@Nullable String note, @Nullable UUID caseId) {
		UUID marketId = MarketScope.require();
		UUID staffId = staffId(staff);
		SosAlertEntity found = loadAt(alertId, lockVersion);
		TransitionResult<SosAlertStatus, Event> result;
		try {
			result = SosAlertLifecycle.TABLE.apply(status(found), Event.RESOLVE, staff, new Context(outcome != null));
		}
		catch (TransitionRejectedException rejection) {
			if (rejection.reason() == TransitionRejectedException.Reason.GUARD_FAILED) {
				throw new InvalidSafeguardingInputException("An SOS alert is resolved only with its outcome.",
						"/outcome", "required");
			}
			throw new SosAlertStateConflictException(rejection);
		}
		if (caseId != null) {
			// Cases arrive with P1.G3-2: until then no case exists in any market, so every caseId names
			// none. P1.G3-2 replaces this with the lookup of the market's case.
			throw new InvalidSafeguardingInputException("The case does not exist in the market.", "/caseId",
					"case_not_found");
		}
		Instant now = this.clock.instant();
		SosOutcome given = Objects.requireNonNull(outcome);
		SosProperties.Settings settings = settings();
		Instant retainedUntil = now.plus(settings.locationRetention());
		found.resolve(given.name(), note, null, staffId, now, retainedUntil);
		record(found, result, given.name(), now);
		this.alerts.saveAndFlush(found);
		recordLocationReads(staff, List.of(found));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("outcome", given.name());
		details.put("noteGiven", note != null);
		this.audit.append(new AuditRecord(staff, RESOLVED_ACTION, SosAlertLifecycle.RECORD_TYPE, found.id().toString(),
				marketId, details));
		this.timers.schedule(new TimerRequest(target(found), PURGE_LOCATION_ACTION, retainedUntil, Map.of(),
				"support.sos-location-purge:" + found.id()));
		return view(found, true, settings);
	}

	// The timers, in the handler's transaction

	/**
	 * The escalation time came (timer {@value #ESCALATE_ACTION}): an alert still OPEN is flagged
	 * {@code escalated} (Q14). Takes the alert's row lock without waiting (NOWAIT), so a staff change
	 * holding it makes the handler fail and retry.
	 */
	void escalate(UUID alertId) {
		if (this.alerts.findById(alertId).isEmpty()) {
			return;
		}
		SosAlertEntity locked = lock(alertId, true);
		if (SosAlertStatus.OPEN.name().equals(locked.getStatus()) && !locked.isEscalated()) {
			locked.escalate();
			this.alerts.saveAndFlush(locked);
		}
	}

	/**
	 * The retention period after RESOLVED ended (timer {@value #PURGE_LOCATION_ACTION}): the
	 * coordinates are deleted (Q7); the accuracy and the times stay. Takes the row lock without
	 * waiting.
	 */
	void purgeLocation(UUID alertId) {
		if (this.alerts.findById(alertId).isEmpty()) {
			return;
		}
		SosAlertEntity locked = lock(alertId, true);
		Instant until = locked.getLocationRetainedUntil();
		if (SosAlertStatus.RESOLVED.name().equals(locked.getStatus()) && locked.hasLocation() && until != null
				&& !this.clock.instant().isBefore(until)) {
			locked.deleteLocation(this.clock.instant());
			this.alerts.saveAndFlush(locked);
		}
	}

	// Helpers

	/** A fix as stored: rounded, with whole metres; fixedAt never later than the receipt. */
	record Location(BigDecimal latitude, BigDecimal longitude, @Nullable Integer accuracyMetres, Instant fixedAt) {

		@Override
		public String toString() {
			return "Location[withheld]";
		}

	}

	/**
	 * The fix to store, or null when it is missing, malformed or out of range (dropped, never refused):
	 * both coordinates within range, and an accuracy, when given, not negative. A fix without a time
	 * takes the receipt time, and so does one the phone dates after the receipt, so that a wrong
	 * phone clock cannot keep later fixes out.
	 */
	static @Nullable Location location(SosAlertView.@Nullable Fix fix, Instant receivedAt,
			SosProperties.Settings settings) {
		if (fix == null || fix.latitude() == null || fix.longitude() == null) {
			return null;
		}
		BigDecimal latitude = fix.latitude().setScale(settings.coordinateDecimalPlaces(), RoundingMode.HALF_UP);
		BigDecimal longitude = fix.longitude().setScale(settings.coordinateDecimalPlaces(), RoundingMode.HALF_UP);
		if (latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
				|| longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
			return null;
		}
		Integer accuracy = null;
		if (fix.accuracyMetres() != null) {
			if (fix.accuracyMetres().signum() < 0 || fix.accuracyMetres().compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
				return null;
			}
			accuracy = fix.accuracyMetres().setScale(0, RoundingMode.HALF_UP).intValueExact();
		}
		Instant fixedAt = (fix.fixedAt() == null || fix.fixedAt().isAfter(receivedAt)) ? receivedAt : fix.fixedAt();
		return new Location(latitude, longitude, accuracy, fixedAt);
	}

	/**
	 * Records in the AuditLog every alert whose coordinates this answer shows the staff user, unless
	 * that user's read of it was recorded less than {@value #LOCATION_READ_AUDIT_MINUTES} minutes ago.
	 * The upsert decides, so two polls at once record it once. IDs only, never the coordinates.
	 */
	private void recordLocationReads(Actor staff, List<SosAlertEntity> shown) {
		UUID marketId = MarketScope.require();
		UUID staffId = staffId(staff);
		Instant now = this.clock.instant();
		Timestamp threshold = Timestamp.from(now.minus(Duration.ofMinutes(LOCATION_READ_AUDIT_MINUTES)));
		List<UUID> recorded = new ArrayList<>();
		for (SosAlertEntity alert : shown) {
			if (!alert.hasLocation()) {
				continue;
			}
			boolean due = !this.jdbc.sql(RECORD_READ)
				.param("alertId", alert.id())
				.param("staffUserId", staffId)
				.param("marketId", marketId)
				.param("now", Timestamp.from(now))
				.param("threshold", threshold)
				.query(UUID.class)
				.list()
				.isEmpty();
			if (due) {
				recorded.add(alert.id());
			}
		}
		for (UUID alertId : recorded) {
			this.audit.append(new AuditRecord(staff, LOCATION_READ_ACTION, SosAlertLifecycle.RECORD_TYPE,
					alertId.toString(), marketId, Map.of()));
		}
	}

	/** The account's provider record, or null when it has none or it cannot be read (never refused). */
	private @Nullable UUID providerRecord(UUID accountId) {
		try {
			return this.providers.recordOf(accountId);
		}
		catch (RuntimeException noRecord) {
			return null;
		}
	}

	/** Whether the provider holds an ACCEPTED assignment on the occurrence; false when it cannot be read. */
	private boolean isCurrentVisit(UUID providerId, UUID occurrenceId) {
		try {
			StaffingView staffed = this.staffing.getWithoutStandings(occurrenceId);
			return staffed.slots()
				.stream()
				.map(StaffingView.Slot::current)
				.filter(Objects::nonNull)
				.anyMatch(current -> current.status() == AssignmentStatus.ACCEPTED
						&& current.providerId().equals(providerId));
		}
		catch (RuntimeException unknown) {
			return false;
		}
	}

	/** The market's settings; the defaults when the market cannot be read (a raise is never refused). */
	private SosProperties.Settings settingsOrDefaults() {
		try {
			return settings();
		}
		catch (RuntimeException unreadable) {
			return this.properties.defaults();
		}
	}

	private SosProperties.Settings settings() {
		return this.properties.forMarket(this.markets.currentMarket().code());
	}

	/** Applies the event; a rejection is a 409 (the rejection is its cause). Writes nothing. */
	static TransitionResult<SosAlertStatus, Event> apply(SosAlertEntity found, Event event, Actor actor,
			Context context) {
		try {
			return SosAlertLifecycle.TABLE.apply(status(found), event, actor, context);
		}
		catch (TransitionRejectedException rejection) {
			throw new SosAlertStateConflictException(rejection);
		}
	}

	/** Stores the new status and its StatusHistory row; the reason is a code, never the note. */
	void record(SosAlertEntity found, TransitionResult<SosAlertStatus, Event> result, @Nullable String reasonCode,
			Instant now) {
		found.moveTo(result.to().name());
		this.history.recordTransition(SosAlertLifecycle.RECORD_TYPE, found.id(), MarketScope.require(), result,
				STAFF_SOURCE, reasonCode, now);
	}

	private static SosAlertStatus status(SosAlertEntity found) {
		return SosAlertStatus.valueOf(found.getStatus());
	}

	private static TimerTarget target(SosAlertEntity alert) {
		return TimerTarget.of(SosAlertLifecycle.RECORD_TYPE, alert.id());
	}

	/**
	 * The alert, read and then locked afresh (Hibernate 7: a lock query on an entity already in the
	 * persistence context would throw on a changed version); without waiting when {@code noWait}.
	 */
	private SosAlertEntity lock(UUID alertId, boolean noWait) {
		SosAlertEntity found = this.entityManager.find(SosAlertEntity.class, alertId);
		if (found == null) {
			throw new SafeguardingNotFoundException();
		}
		if (noWait) {
			this.entityManager.refresh(found, LockModeType.PESSIMISTIC_WRITE,
					Map.of("jakarta.persistence.lock.timeout", 0));
		}
		else {
			this.entityManager.refresh(found, LockModeType.PESSIMISTIC_WRITE);
		}
		return found;
	}

	private SosAlertEntity load(UUID alertId) {
		return this.alerts.findById(alertId).orElseThrow(SafeguardingNotFoundException::new);
	}

	private SosAlertEntity loadAt(UUID alertId, long lockVersion) {
		SosAlertEntity found = load(alertId);
		if (found.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(SosAlertEntity.class, alertId);
		}
		return found;
	}

	private static UUID staffId(Actor staff) {
		if (staff.type() != ActorType.STAFF) {
			throw new AccessNotPermittedException();
		}
		return UUID.fromString(staff.id());
	}

	// Views

	private static SosAlertView.Mine mine(SosAlertEntity found) {
		return new SosAlertView.Mine(found.id(), status(found), found.getRaisedAt(), found.getAcknowledgedAt(),
				found.getResolvedAt());
	}

	private static SosAlertView view(SosAlertEntity found, boolean withLocation, SosProperties.Settings settings) {
		SosAlertView.Location location = null;
		if (withLocation && found.hasLocation()) {
			Instant fixedAt = Objects.requireNonNull(found.getFixedAt());
			Instant receivedAt = Objects.requireNonNull(found.getReceivedAt());
			location = new SosAlertView.Location(Objects.requireNonNull(found.getLatitude()),
					Objects.requireNonNull(found.getLongitude()), found.getAccuracyMetres(), fixedAt, receivedAt,
					Duration.between(fixedAt, receivedAt).compareTo(settings.fixStaleAfter()) > 0);
		}
		return new SosAlertView(found.id(), found.getProviderAccountId(), found.getProviderId(), found.getOccurrenceId(),
				status(found), found.getRaisedAt(), found.getLastRaisedAt(), found.isEscalated(), location,
				found.getLocationRetainedUntil(), found.getLocationDeletedAt(), found.getAcknowledgedAt(),
				found.getAcknowledgedBy(), found.getResolvedAt(), found.getResolvedBy(),
				(found.getOutcome() == null) ? null : SosOutcome.valueOf(found.getOutcome()),
				withLocation ? found.getResolutionNote() : null, found.getCaseId(), found.getVersion());
	}

}
