package com.homeservice.api.assignment;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

/**
 * How many candidate searches run at once in this instance
 * ({@code home-service.assignment.max-concurrent-searches}): each holds a database connection for its
 * whole run and waits on the shared {@link ProviderChecks} pool, so unbounded searches could take
 * every connection of the pool and starve their own checks. One more search waits up to
 * {@code search-admission-wait} for a turn, then is refused with {@link CandidateSearchBusyException}.
 */
@Component
class SearchAdmission {

	private final Semaphore turns;

	private final AssignmentProperties properties;

	SearchAdmission(AssignmentProperties properties) {
		this.properties = properties;
		this.turns = new Semaphore(properties.maxConcurrentSearches(), true);
	}

	/** A turn, released by closing it. */
	Turn enter() {
		boolean entered;
		try {
			entered = this.turns.tryAcquire(this.properties.searchAdmissionWait().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			entered = false;
		}
		if (!entered) {
			throw new CandidateSearchBusyException(this.properties.searchAdmissionWait());
		}
		return this.turns::release;
	}

	/** Searches running now, for tests. */
	int running() {
		return this.properties.maxConcurrentSearches() - this.turns.availablePermits();
	}

	interface Turn extends AutoCloseable {

		@Override
		void close();

	}

}
