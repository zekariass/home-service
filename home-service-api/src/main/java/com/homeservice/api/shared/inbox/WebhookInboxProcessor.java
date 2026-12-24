package com.homeservice.api.shared.inbox;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.SmartLifecycle;

import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;

/**
 * Processes stored webhooks on this API instance: polls {@code shared_webhook_inbox} and runs each
 * message's {@link WebhookHandler}. Every instance runs one; the database makes sure each message
 * is processed once.
 */
class WebhookInboxProcessor implements SmartLifecycle {

	static final DurableWorkQueue.Definition TABLE = new DurableWorkQueue.Definition("shared_webhook_inbox",
			"source", WebhookStatus.RECEIVED.name(), WebhookStatus.PROCESSED.name(), WebhookStatus.DEAD.name(),
			"processed_at", "market_id");

	private final QueueWorker<WebhookMessage> worker;

	private final boolean autoStartup;

	WebhookInboxProcessor(DurableWorkQueue<WebhookMessage> queue, List<WebhookHandler> handlers,
			QueueWorker.Settings settings, boolean autoStartup) {
		Map<String, WebhookHandler> bySource = handlers.stream()
			.collect(Collectors.toMap(WebhookHandler::source, Function.identity(), (first, second) -> {
				throw new IllegalStateException("Two webhook handlers for source '" + first.source() + "': "
						+ first.getClass().getName() + " and " + second.getClass().getName());
			}));
		this.worker = new QueueWorker<>(queue, settings, bySource.keySet(),
				message -> bySource.get(message.source()).handle(message));
		this.autoStartup = autoStartup;
	}

	/** Claims and processes one batch of waiting messages now. For tests. */
	int processWaitingMessages() {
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
