package com.homeservice.api.shared.timers;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.SmartLifecycle;

import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;

/**
 * Fires due timers on this API instance: polls {@code shared_timer} and runs each due timer's
 * {@link TimerHandler}. Every instance runs one; the database makes sure each timer fires once.
 * Starts after, and stops before, the rest of the application.
 */
class TimerScheduler implements SmartLifecycle {

	static final DurableWorkQueue.Definition TABLE = new DurableWorkQueue.Definition("shared_timer", "action",
			TimerStatus.SCHEDULED.name(), TimerStatus.FIRED.name(), TimerStatus.DEAD.name(), "fired_at", "market_id");

	private final QueueWorker<Timer> worker;

	private final boolean autoStartup;

	TimerScheduler(DurableWorkQueue<Timer> queue, List<TimerHandler> handlers, QueueWorker.Settings settings,
			boolean autoStartup) {
		Map<String, TimerHandler> byAction = handlers.stream()
			.collect(Collectors.toMap(TimerHandler::action, Function.identity(), (first, second) -> {
				throw new IllegalStateException("Two timer handlers for action '" + first.action() + "': "
						+ first.getClass().getName() + " and " + second.getClass().getName());
			}));
		this.worker = new QueueWorker<>(queue, settings, byAction.keySet(),
				timer -> byAction.get(timer.action()).handle(timer));
		this.autoStartup = autoStartup;
	}

	/** Claims and fires one batch of due timers now. For tests. */
	int fireDueTimers() {
		return worker.pollOnce();
	}

	@Override
	public void start() {
		worker.start();
	}

	@Override
	public void stop() {
		worker.stop();
	}

	@Override
	public boolean isRunning() {
		return worker.isRunning();
	}

	@Override
	public boolean isAutoStartup() {
		return autoStartup;
	}

}
