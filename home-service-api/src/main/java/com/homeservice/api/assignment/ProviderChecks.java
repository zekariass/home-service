package com.homeservice.api.assignment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.persistence.LockWaits;
import com.homeservice.api.assignment.persistence.SearchPointQueries;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderEligibilityView;
import com.homeservice.api.provider.ProviderInvalidInputException;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The per-provider checks of a candidate search, run for a batch of providers at once on a small
 * shared pool of threads, each provider in its own short transaction in the search's market: the
 * provider module's eligibility check (about fifteen queries per provider, so the search's time
 * budget does not allow them one after another), and whether the provider's search point is still
 * current for their home location (read only: a point that is not current is reconciled by the
 * search itself, in its own transaction, because that may redraw it).
 * <p>
 * The pool is shared by every search and bounded ({@value #THREADS} threads), so searches use at most
 * that many extra database connections together. A search waits for them while it holds its own
 * connection, so the connection pool must leave {@value #THREADS} connections beyond the searches
 * running at once; when it does not, a check waits for a connection and the search fails after the
 * pool's connection timeout rather than deadlocking. The eligibility check with vetting details records
 * the provider module's access entry in its own transaction, so it stays recorded even if the search
 * fails later; the details were read. Follow-up: a bulk eligibility read in the provider module
 * replaces this.
 */
@Component
class ProviderChecks implements DisposableBean {

	static final int THREADS = 4;

	private static final long TIMEOUT_SECONDS = 30;

	private final ProviderEligibilityService eligibility;

	private final ProviderDirectory directory;

	private final SearchPointQueries points;

	private final LockWaits lockWaits;

	private final TransactionTemplate transactions;

	private final ExecutorService pool;

	ProviderChecks(ProviderEligibilityService eligibility, ProviderDirectory directory, SearchPointQueries points,
			LockWaits lockWaits, PlatformTransactionManager transactionManager) {
		this.eligibility = eligibility;
		this.directory = directory;
		this.points = points;
		this.lockWaits = lockWaits;
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		AtomicInteger counter = new AtomicInteger();
		this.pool = Executors.newFixedThreadPool(THREADS, runnable -> {
			Thread thread = new Thread(runnable, "assignment-provider-checks-" + counter.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});
	}

	/**
	 * What the checks found for one provider.
	 * @param eligibility the provider module's eligibility; null when the service's risk tier has no
	 * requirement set ({@code requirementsMissing}) or the provider is gone
	 * @param pointCurrent the provider has a search point, not awaiting review, and their home is in
	 * the annulus around it
	 */
	record Outcome(@Nullable ProviderEligibilityView eligibility, boolean requirementsMissing, boolean providerGone,
			boolean pointCurrent) {

	}

	/** Runs the checks for these providers in the current market, in parallel, and waits for them all. */
	Map<UUID, Outcome> check(List<UUID> providerIds, String serviceCode, ProviderAccess access, @Nullable Actor viewer,
			int minOffsetMeters, int maxOffsetMeters) {
		UUID marketId = MarketScope.require();
		Map<String, String> context = MDC.getCopyOfContextMap();
		Map<UUID, Future<Outcome>> futures = new LinkedHashMap<>();
		for (UUID providerId : providerIds) {
			futures.put(providerId, this.pool.submit(() -> {
				Map<String, String> previous = MDC.getCopyOfContextMap();
				if (context != null) {
					MDC.setContextMap(context);
				}
				try {
					// A check of a vetting-details viewer appends to the market's AuditLog chain; if the
					// caller's transaction holds it, the bounded wait fails the search instead of hanging.
					return MarketScope.call(marketId, () -> LockWaits.translate("A provider check",
							() -> this.transactions.execute(status -> {
								this.lockWaits.bound(SearchPoints.OWN_TRANSACTION_LOCK_WAIT);
								return checkOne(providerId, serviceCode, access, viewer, minOffsetMeters,
										maxOffsetMeters);
							})));
				}
				finally {
					if (previous != null) {
						MDC.setContextMap(previous);
					}
					else {
						MDC.clear();
					}
				}
			}));
		}
		// One deadline for the whole batch; the first failure cancels the checks still waiting.
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
		Map<UUID, Outcome> outcomes = new LinkedHashMap<>();
		try {
			for (Map.Entry<UUID, Future<Outcome>> entry : futures.entrySet()) {
				long left = Math.max(0, deadline - System.nanoTime());
				outcomes.put(entry.getKey(), Objects.requireNonNull(entry.getValue().get(left, TimeUnit.NANOSECONDS)));
			}
		}
		catch (ExecutionException ex) {
			cancel(futures);
			if (ex.getCause() instanceof RuntimeException runtime) {
				throw runtime;
			}
			throw new IllegalStateException("A provider check of the candidate search failed", ex.getCause());
		}
		catch (TimeoutException ex) {
			cancel(futures);
			throw new IllegalStateException("The provider checks of the candidate search took longer than "
					+ TIMEOUT_SECONDS + " s", ex);
		}
		catch (InterruptedException ex) {
			cancel(futures);
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for the provider checks", ex);
		}
		return outcomes;
	}

	private static void cancel(Map<UUID, Future<Outcome>> futures) {
		futures.values().forEach(future -> future.cancel(true));
	}

	private Outcome checkOne(UUID providerId, String serviceCode, ProviderAccess access, @Nullable Actor viewer,
			int minOffsetMeters, int maxOffsetMeters) {
		ProviderEligibilityView view;
		try {
			view = this.eligibility.check(providerId, serviceCode, access, viewer);
		}
		catch (ProviderInvalidInputException ex) {
			return new Outcome(null, true, false, pointCurrent(providerId, minOffsetMeters, maxOffsetMeters));
		}
		catch (ProviderNotFoundException ex) {
			return new Outcome(null, false, true, false);
		}
		return new Outcome(view, false, false, pointCurrent(providerId, minOffsetMeters, maxOffsetMeters));
	}

	private boolean pointCurrent(UUID providerId, int minOffsetMeters, int maxOffsetMeters) {
		GeoPoint home = this.directory.homeLocation(providerId).orElse(null);
		if (home == null) {
			return false;
		}
		SearchPointQueries.PointState state = this.points.find(List.of(providerId)).get(providerId);
		return state != null && !state.reviewRequired() && this.points.homeWithinAnnulus(providerId, home.latitude(),
				home.longitude(), minOffsetMeters, maxOffsetMeters);
	}

	@Override
	public void destroy() {
		this.pool.shutdownNow();
	}

}
