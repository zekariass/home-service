package com.homeservice.api.shared.work;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One worker polling a {@link DurableWorkQueue} on its own thread: every {@code pollInterval} it
 * claims up to {@code batchSize} due items whose key it has a handler for, and executes them one
 * by one. A worker only claims keys in {@code keys}, so during a rolling deployment an old
 * instance never claims (and fails) work whose handler only the new version has.
 * <p>
 * Every API instance runs its own worker; they coordinate only through the database.
 * {@link #stop()} waits for the item in progress, then gives up the leases on items claimed but
 * not started, so a restart loses nothing and delays nothing by more than a poll interval.
 *
 * @param <T> the work item type
 */
public final class QueueWorker<T> {

	private static final Logger log = LoggerFactory.getLogger(QueueWorker.class);

	/**
	 * How a worker polls.
	 *
	 * @param workerId this worker's identity in {@code locked_by}; unique per instance
	 * @param pollInterval wait between polls when there is no more due work
	 * @param batchSize most items claimed per poll
	 * @param lease how long a claim lasts
	 * @param executionTimeout transaction timeout of one item, in whole seconds (at least one);
	 *     shorter than the lease. It is checked only when a statement runs (see
	 *     {@link DurableWorkQueue#execute})
	 * @param retryPolicy retries and backoff for failing items
	 * @param shutdownTimeout how long {@link #stop()} waits for the item in progress
	 * @throws IllegalArgumentException at startup if the execution timeout is not shorter than the
	 *     lease, or the batch size is not positive
	 */
	public record Settings(String workerId, Duration pollInterval, int batchSize, Duration lease,
			Duration executionTimeout, RetryPolicy retryPolicy, Duration shutdownTimeout) {

		public Settings {
			if (batchSize < 1) {
				throw new IllegalArgumentException(workerId + ": batch size must be positive, was " + batchSize);
			}
			if (executionTimeout.compareTo(Duration.ofSeconds(1)) < 0 || executionTimeout.compareTo(lease) >= 0) {
				throw new IllegalArgumentException(workerId + ": execution timeout " + executionTimeout
						+ " must be at least one second and shorter than the lease " + lease);
			}
		}

	}

	private final DurableWorkQueue<T> queue;

	private final Settings settings;

	private final Set<String> keys;

	private final Consumer<T> work;

	private final Object lifecycleMonitor = new Object();

	private volatile boolean running;

	/** Set while stopping, so the worker thread leaves the rest of its batch for other workers. */
	private volatile boolean stopping;

	private @Nullable ScheduledExecutorService executor;

	public QueueWorker(DurableWorkQueue<T> queue, Settings settings, Set<String> keys, Consumer<T> work) {
		this.queue = queue;
		this.settings = settings;
		this.keys = Set.copyOf(keys);
		this.work = work;
	}

	/** A worker ID unique to this process and worker, for {@code locked_by}. */
	public static String newWorkerId(String name) {
		return name + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

	public Settings settings() {
		return settings;
	}

	public void start() {
		synchronized (lifecycleMonitor) {
			if (running) {
				return;
			}
			if (keys.isEmpty()) {
				log.info("{}: no handlers registered, not polling {}", settings.workerId(), queue.definition().table());
				return;
			}
			running = true;
			stopping = false;
			ScheduledExecutorService newExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
				Thread thread = new Thread(runnable, settings.workerId());
				thread.setDaemon(true);
				return thread;
			});
			newExecutor.scheduleWithFixedDelay(this::pollSafely, 0, settings.pollInterval().toMillis(),
					TimeUnit.MILLISECONDS);
			executor = newExecutor;
			log.info("{}: polling {} for {}", settings.workerId(), queue.definition().table(), keys);
		}
	}

	public void stop() {
		synchronized (lifecycleMonitor) {
			if (!running) {
				return;
			}
			running = false;
			stopping = true;
			ScheduledExecutorService current = executor;
			executor = null;
			if (current != null) {
				current.shutdown();
				try {
					if (!current.awaitTermination(settings.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
						log.warn("{}: item still running after {}, interrupting", settings.workerId(),
								settings.shutdownTimeout());
						current.shutdownNow();
					}
				}
				catch (InterruptedException interrupted) {
					current.shutdownNow();
					Thread.currentThread().interrupt();
				}
			}
			int released = queue.release(settings.workerId());
			log.info("{}: stopped, released {} claimed items", settings.workerId(), released);
		}
	}

	public boolean isRunning() {
		return running;
	}

	/**
	 * Claims and executes one batch, and returns how many items were claimed. Exposed for tests;
	 * the worker thread calls it repeatedly while it is running.
	 */
	public int pollOnce() {
		List<DurableWorkQueue.Claim> claimed = queue.claim(settings.workerId(), keys, settings.batchSize(),
				settings.lease());
		for (DurableWorkQueue.Claim claim : claimed) {
			if (stopping || Thread.currentThread().isInterrupted()) {
				// The rest stay claimed until stop() releases them.
				break;
			}
			queue.execute(claim, work, settings.retryPolicy(), settings.executionTimeout());
		}
		return claimed.size();
	}

	private void pollSafely() {
		try {
			// Keep going while full batches come back: there may be more due work.
			while (running && pollOnce() == settings.batchSize()) {
				// next batch
			}
		}
		catch (RuntimeException | Error failure) {
			// For example the database is unreachable. Leases expire, so nothing is lost; retry next
			// poll. Catching here also keeps the scheduled task alive: an escaping exception would
			// silently cancel all later polls.
			log.error("{}: poll failed", settings.workerId(), failure);
		}
	}

}
