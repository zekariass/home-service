package com.homeservice.api.assignment;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.assignment.persistence.LockWaits;
import com.homeservice.api.assignment.persistence.SearchPointQueries;
import com.homeservice.api.assignment.persistence.SearchPointQueries.PointState;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Providers' obfuscated search points (assignment.yaml CANDIDATE SEARCH, "DISTANCES COME FROM AN
 * OBFUSCATED SEARCH POINT, NEVER FROM THE HOME LOCATION"; Q12, Q20). Reads run in the caller's
 * transaction; draws, redraws and the cap each commit in their own (in the caller's market scope).
 * <p>
 * A point is drawn when assignment first needs it, for a provider with a home location: a uniformly
 * random bearing and a distance drawn uniformly over the area of the annulus between the market's
 * minimum and maximum offset, from a {@link SecureRandom}, projected by PostGIS on WGS 84. It stays as
 * stable as it can, because every redraw is one more sample around the home: when the home moves
 * but is still within the annulus around the point, the point is kept; only a home outside it draws
 * a new point, at most {@code providerSearchPointRedrawsPerYear} times in any 365 days. A redraw over
 * the cap keeps the old point and leaves the provider out of every search until staff review it,
 * with an AuditLog entry ({@value #REDRAW_LIMIT_ACTION}) and a
 * {@link ProviderSearchPointReviewRequired} event. A removed home keeps the point, unused.
 * <p>
 * The home location is read from the provider module's {@link ProviderDirectory#homeLocation}, one
 * provider at a time, and passed to PostGIS as bound parameters only; it is never stored, logged or
 * returned.
 */
@Component
class SearchPoints {

	static final String REDRAW_LIMIT_ACTION = "assignment.search-point-redraw-limit";

	static final String POINT_TYPE = "assignment.search-point";

	/**
	 * How long a transaction this class or {@link ProviderChecks} starts on another connection waits
	 * for a lock. Long enough for another search's short AuditLog append; a caller that holds the
	 * market's AuditLog chain itself gets a {@link org.springframework.dao.CannotAcquireLockException}
	 * after it, instead of waiting forever for its own commit.
	 */
	static final Duration OWN_TRANSACTION_LOCK_WAIT = Duration.ofSeconds(5);

	private static final Duration REDRAW_PERIOD = Duration.ofDays(365);

	private final SearchPointQueries points;

	private final ProviderDirectory providers;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final LockWaits lockWaits;

	private final Clock clock;

	private final TransactionTemplate own;

	private final SecureRandom random = new SecureRandom();

	SearchPoints(SearchPointQueries points, ProviderDirectory providers, AuditLog audit,
			ApplicationEventPublisher events, LockWaits lockWaits, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.points = points;
		this.lockWaits = lockWaits;
		this.providers = providers;
		this.audit = audit;
		this.events = events;
		this.own = new TransactionTemplate(transactionManager);
		this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/** Whether a provider's point can be used for distances now, after {@link #reconcile}. */
	enum Usability {

		/** The point is current: the home is within the annulus around it. */
		USABLE,

		/** The point was drawn or redrawn just now. */
		CHANGED,

		/** The provider has no home location: no distance, in neither list. */
		NO_HOME,

		/** A redraw was refused by the yearly cap, or is in another transaction's hands. */
		NOT_AVAILABLE

	}

	/**
	 * Draws a point for each of these providers that has none and has a home location. One home read
	 * per provider without a point, so only the first search of a provider pays for it.
	 */
	void ensure(Collection<UUID> providerIds, AssignmentProperties.Market settings) {
		this.own.executeWithoutResult(status -> {
			Map<UUID, PointState> existing = this.points.find(providerIds);
			for (UUID providerId : providerIds) {
				if (!existing.containsKey(providerId)) {
					this.providers.homeLocation(providerId).ifPresent(home -> draw(providerId, home, settings));
				}
			}
		});
	}

	/**
	 * Checks a provider's point against their current home location, and redraws it if the home has
	 * left the annulus (subject to the cap). Used for every provider a search is about to list, so a
	 * listed distance always comes from a current point.
	 */
	Usability reconcile(UUID providerId, AssignmentProperties.Market settings) {
		Optional<GeoPoint> home = this.providers.homeLocation(providerId);
		if (home.isEmpty()) {
			return Usability.NO_HOME;
		}
		GeoPoint at = home.get();
		Map<UUID, PointState> found = this.points.find(Set.of(providerId));
		if (found.containsKey(providerId)) {
			if (found.get(providerId).reviewRequired()) {
				return Usability.NOT_AVAILABLE;
			}
			if (this.points.homeWithinAnnulus(providerId, at.latitude(), at.longitude(),
					settings.providerSearchPointMinOffsetMeters(), settings.providerSearchPointMaxOffsetMeters())) {
				return Usability.USABLE;
			}
		}
		// A draw, a redraw or the cap: committed on their own, so they stand even if the caller's
		// transaction fails later, and the AuditLog entry of the cap never holds the market's audit
		// chain for the rest of a search (whose eligibility checks append to it on other connections).
		// Its lock waits are bounded: a caller that has appended to the chain would wait for itself.
		return Objects.requireNonNull(LockWaits.translate("A search point's change",
				() -> this.own.execute(status -> {
					this.lockWaits.bound(OWN_TRANSACTION_LOCK_WAIT);
					return change(providerId, at, settings);
				})));
	}

	private Usability change(UUID providerId, GeoPoint at, AssignmentProperties.Market settings) {
		if (!this.points.find(Set.of(providerId)).containsKey(providerId)) {
			draw(providerId, at, settings);
			return Usability.CHANGED;
		}
		// The home left the annulus: a redraw, under the point's lock. Another search redrawing it at
		// the same moment holds the lock; this one leaves the provider out rather than wait.
		Optional<PointState> locked = this.points.lockIfFree(providerId);
		if (locked.isEmpty() || locked.get().reviewRequired()) {
			return Usability.NOT_AVAILABLE;
		}
		if (this.points.homeWithinAnnulus(providerId, at.latitude(), at.longitude(),
				settings.providerSearchPointMinOffsetMeters(), settings.providerSearchPointMaxOffsetMeters())) {
			return Usability.USABLE;
		}
		Instant now = this.clock.instant();
		int redraws = this.points.redrawsSince(providerId, now.minus(REDRAW_PERIOD));
		if (redraws >= settings.providerSearchPointRedrawsPerYear()) {
			this.points.markReviewRequired(providerId, now);
			UUID marketId = MarketScope.require();
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("providerId", providerId.toString());
			details.put("redrawsInPeriod", redraws);
			this.audit.append(new AuditRecord(Actor.system("assignment"), REDRAW_LIMIT_ACTION, POINT_TYPE,
					providerId.toString(), marketId, details));
			this.events.publishEvent(new ProviderSearchPointReviewRequired(UuidV7.next(), marketId, providerId));
			return Usability.NOT_AVAILABLE;
		}
		Offset offset = offset(settings);
		this.points.redraw(providerId, at.latitude(), at.longitude(), offset.meters(), offset.azimuth(), now);
		return Usability.CHANGED;
	}

	/** Deletes the provider's point and its redraws (offboarding). */
	void delete(UUID providerId) {
		this.points.delete(providerId);
	}

	private void draw(UUID providerId, GeoPoint home, AssignmentProperties.Market settings) {
		Offset offset = offset(settings);
		this.points.insert(providerId, home.latitude(), home.longitude(), offset.meters(), offset.azimuth(),
				this.clock.instant());
	}

	/**
	 * A uniformly random bearing, and a distance uniform over the annulus's area: the square root of
	 * a uniform value between the squared radii.
	 */
	private Offset offset(AssignmentProperties.Market settings) {
		double min = settings.providerSearchPointMinOffsetMeters();
		double max = settings.providerSearchPointMaxOffsetMeters();
		double meters = Math.sqrt(min * min + this.random.nextDouble() * (max * max - min * min));
		return new Offset(meters, 2 * Math.PI * this.random.nextDouble());
	}

	private record Offset(double meters, double azimuth) {

	}

}
