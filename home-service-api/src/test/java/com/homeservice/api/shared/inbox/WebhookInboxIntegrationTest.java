package com.homeservice.api.shared.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;
import com.homeservice.api.shared.work.RetryPolicy;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * The webhook inbox (Design §15.8, §10.10): inbound webhooks are stored once per source and event
 * ID, redacted, and processed asynchronously exactly once, with retries. Each test uses its own
 * source and its own processor instances, so the application's processor never takes its messages.
 */
@IntegrationTest
class WebhookInboxIntegrationTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	@Autowired
	WebhookInbox inbox;

	@Autowired
	DurableWorkQueue<WebhookMessage> webhookInboxQueue;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	Clock clock;

	@Autowired
	MeterRegistry meterRegistry;

	private final String source = "test-gateway-" + UUID.randomUUID();

	/** The market the test's webhooks belong to, as a gateway adapter would resolve it. */
	private final UUID market = UuidV7.next();

	private final Map<String, AtomicInteger> processed = new ConcurrentHashMap<>();

	private final List<WebhookInboxProcessor> processors = new ArrayList<>();

	@AfterEach
	void stopProcessors() {
		processors.forEach(WebhookInboxProcessor::stop);
	}

	@Test
	void duplicateWebhookIsStoredAndProcessedOnce() {
		InboundWebhook webhook = webhook("evt-1", "{\"status\":\"success\"}");

		WebhookReceipt first = inbox.store(webhook);
		WebhookReceipt redelivered = inbox.store(webhook);

		assertThat(first.duplicate()).isFalse();
		assertThat(redelivered.duplicate()).isTrue();
		assertThat(redelivered.messageId()).isEqualTo(first.messageId());

		processor("instance-a", fastRetries(), this::count).start();
		await().atMost(TIMEOUT)
			.untilAsserted(() -> assertThat(status(first.messageId())).isEqualTo(WebhookStatus.PROCESSED));

		// The gateway retries once more, after processing: still one message, still processed once.
		WebhookReceipt late = inbox.store(webhook);
		assertThat(late.duplicate()).isTrue();
		assertThat(rows("evt-1")).isEqualTo(1);
		assertThat(processed).containsOnlyKeys("evt-1");
		assertThat(processed.get("evt-1")).hasValue(1);
	}

	@Test
	void duplicateWithADifferentBodyIsFlaggedAndItsBodyDropped() {
		WebhookReceipt first = inbox.store(webhook("evt-reused", "{\"status\":\"pending\"}"));
		WebhookReceipt sameBody = inbox.store(webhook("evt-reused", "{\"status\":\"pending\"}"));
		WebhookReceipt otherBody = inbox.store(webhook("evt-reused", "{\"status\":\"success\"}"));

		assertThat(sameBody.duplicate()).isTrue();
		assertThat(sameBody.payloadMismatch()).isFalse();
		assertThat(otherBody.duplicate()).isTrue();
		assertThat(otherBody.payloadMismatch()).isTrue();
		assertThat(otherBody.messageId()).isEqualTo(first.messageId());
		assertThat(find(first.messageId()).orElseThrow().payload()).isEqualTo("{\"status\":\"pending\"}");
	}

	@Test
	void simultaneousDeliveriesOfOneWebhookStoreOneMessage() throws Exception {
		int deliveries = 8;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(deliveries);
		try {
			List<Future<WebhookReceipt>> receipts = new ArrayList<>();
			for (int i = 0; i < deliveries; i++) {
				receipts.add(pool.submit(() -> {
					start.await();
					return inbox.store(webhook("evt-concurrent", "{}"));
				}));
			}
			start.countDown();
			int stored = 0;
			for (Future<WebhookReceipt> receipt : receipts) {
				stored += receipt.get(20, TimeUnit.SECONDS).duplicate() ? 0 : 1;
			}
			assertThat(stored).isEqualTo(1);
			assertThat(rows("evt-concurrent")).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void eachMessageIsProcessedOnceWithTwoInstancesRunning() {
		int count = 40;
		for (int i = 0; i < count; i++) {
			inbox.store(webhook("evt-" + i, "{}"));
		}
		Consumer<WebhookMessage> slowHandler = message -> {
			count(message);
			pause(5);
		};
		processor("instance-a", fastRetries(), slowHandler, 1).start();
		processor("instance-b", fastRetries(), slowHandler, 1).start();

		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(inStatus(WebhookStatus.PROCESSED)).isEqualTo(count));
		assertThat(processed).hasSize(count);
		assertThat(processed.values()).allSatisfy(times -> assertThat(times).hasValue(1));
	}

	@Test
	void failingHandlerIsRetriedThenMarkedDead() {
		WebhookReceipt receipt = inbox.store(webhook("evt-poison", "{}"));
		WebhookInboxProcessor processor = processor("instance-a", fastRetries(), message -> {
			count(message);
			throw new IllegalStateException("simulated handler failure");
		});

		for (int attempt = 0; attempt < fastRetries().maxAttempts(); attempt++) {
			processor.processWaitingMessages();
		}

		WebhookMessage dead = find(receipt.messageId()).orElseThrow();
		assertThat(dead.status()).isEqualTo(WebhookStatus.DEAD);
		assertThat(dead.attempts()).isEqualTo(3);
		assertThat(dead.lastError()).contains("simulated handler failure");
		assertThat(processed.get("evt-poison")).hasValue(3);
		assertThat(processor.processWaitingMessages()).isZero();
		assertThat(meterRegistry.get("homeservice.inbox.dead").gauge().value()).isGreaterThanOrEqualTo(1.0);
	}

	@Test
	void handlerSeesTheStoredMessage() {
		inbox.store(webhook("evt-seen", "{\"amount\":\"100\"}"));
		List<WebhookMessage> seen = new CopyOnWriteArrayList<>();
		processor("instance-a", fastRetries(), seen::add).processWaitingMessages();

		assertThat(seen).singleElement().satisfies(message -> {
			assertThat(message.source()).isEqualTo(source);
			assertThat(message.externalEventId()).isEqualTo("evt-seen");
			assertThat(message.payload()).isEqualTo("{\"amount\":\"100\"}");
			assertThat(message.headers()).containsEntry("x-gateway-signature", "fake-signature");
		});
	}

	@Test
	void handlerRunsInTheWebhooksMarket() {
		UUID otherMarket = UuidV7.next();
		inbox.store(webhook("evt-market", "{}"));
		// Stored from a request in another market: the message keeps the market the adapter resolved.
		MarketScope.run(UuidV7.next(), () -> inbox.store(new InboundWebhook(source, "evt-other-market", Map.of(), "{}",
				otherMarket)));
		Map<String, Optional<UUID>> marketAtProcessing = new ConcurrentHashMap<>();
		Map<String, Boolean> transactionAtProcessing = new ConcurrentHashMap<>();
		processor("instance-a", fastRetries(), message -> {
			marketAtProcessing.put(message.externalEventId(), MarketScope.current());
			transactionAtProcessing.put(message.externalEventId(),
					TransactionSynchronizationManager.isActualTransactionActive());
		}).processWaitingMessages();

		assertThat(marketAtProcessing).containsEntry("evt-market", Optional.of(market))
			.containsEntry("evt-other-market", Optional.of(otherMarket));
		assertThat(transactionAtProcessing).containsEntry("evt-market", true);
		assertThat(find("evt-market").orElseThrow().marketId()).isEqualTo(market);
		assertThat(findIn(otherMarket, "evt-other-market").orElseThrow().marketId()).isEqualTo(otherMarket);
	}

	@Test
	void aWebhookWithoutAMarketIsRejectedBeforeItIsStored() {
		// The handler runs inside a transaction and cannot enter a market there, so the adapter must
		// resolve the market first; there is no platform-wide fallback.
		assertThatNullPointerException()
			.isThrownBy(() -> new InboundWebhook(source, "evt-no-market", Map.of(), "{}", null))
			.withMessageContaining("marketId");
		assertThat(find("evt-no-market")).isEmpty();
	}

	@Test
	void overdueMessagesAreReportedByALagGauge() {
		WebhookReceipt receipt = inbox.store(webhook("evt-overdue", "{}"));
		// No processor handles this test's source; make the message an hour overdue.
		jdbc.sql("UPDATE shared_webhook_inbox SET next_attempt_at = now() - interval '1 hour' WHERE id = :id")
			.param("id", receipt.messageId())
			.update();

		assertThat(meterRegistry.get("homeservice.inbox.lag").gauge().value()).isGreaterThanOrEqualTo(3500.0);
	}

	@Test
	void credentialHeadersAreNeverStoredAndRedactorsRunBeforeStoring() {
		WebhookRedactor maskAccount = new WebhookRedactor() {

			@Override
			public String source() {
				return source;
			}

			@Override
			public InboundWebhook redact(InboundWebhook webhook) {
				return webhook.withPayload(webhook.payload().replaceAll("\"account\":\"[^\"]*\"", "\"account\":\"***\""));
			}

		};
		JdbcWebhookInbox redactingInbox = new JdbcWebhookInbox(jdbc, clock, jsonMapper, new WebhookRowMapper(jsonMapper),
				List.of(maskAccount));

		WebhookReceipt receipt = redactingInbox.store(new InboundWebhook(source, "evt-redact",
				Map.of("Authorization", "Bearer fake-token", "Cookie", "session=fake", "X-Gateway-Signature", "sig"),
				"{\"account\":\"1000123456789\",\"status\":\"success\"}", market));

		WebhookMessage stored = find(receipt.messageId()).orElseThrow();
		assertThat(stored.headers()).containsOnlyKeys("x-gateway-signature");
		assertThat(stored.payload()).isEqualTo("{\"account\":\"***\",\"status\":\"success\"}");
	}

	@Test
	void webhookStoredInARolledBackTransactionIsNotKept() {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			inbox.store(webhook("evt-rolled-back", "{}"));
			status.setRollbackOnly();
		});

		assertThat(find("evt-rolled-back")).isEmpty();
	}

	@Test
	void aMarketCannotFindAnotherMarketsMessages() {
		UUID otherMarket = UuidV7.next();
		WebhookReceipt receipt = inbox.store(webhook("evt-private", "{}"));

		MarketScope.run(otherMarket, () -> {
			assertThat(inbox.find(receipt.messageId())).isEmpty();
			assertThat(inbox.find(source, "evt-private")).isEmpty();
		});
		assertThat(find(receipt.messageId())).isPresent();
		assertThat(find("evt-private")).isPresent();
		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> inbox.find(receipt.messageId()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> inbox.find(source, "evt-private"));
	}

	@Test
	void theSameEventIdForAnotherMarketIsRejectedWithoutRevealingTheStoredMessage() {
		inbox.store(webhook("evt-shared-id", "{}"));

		assertThatExceptionOfType(WebhookMarketConflictException.class)
			.isThrownBy(() -> inbox.store(new InboundWebhook(source, "evt-shared-id", Map.of(), "{}", UuidV7.next())))
			.withMessageNotContaining(market.toString());
		assertThat(rows("evt-shared-id")).isEqualTo(1);
		assertThat(find("evt-shared-id").orElseThrow().marketId()).isEqualTo(market);
	}

	/** The test market's message with this ID. */
	private Optional<WebhookMessage> find(UUID messageId) {
		return MarketScope.call(market, () -> inbox.find(messageId));
	}

	/** The test market's message with this external event ID. */
	private Optional<WebhookMessage> find(String externalEventId) {
		return findIn(market, externalEventId);
	}

	private Optional<WebhookMessage> findIn(UUID marketId, String externalEventId) {
		return MarketScope.call(marketId, () -> inbox.find(source, externalEventId));
	}

	private InboundWebhook webhook(String externalEventId, String payload) {
		return new InboundWebhook(source, externalEventId, Map.of("X-Gateway-Signature", "fake-signature"), payload,
				market);
	}

	private WebhookInboxProcessor processor(String name, RetryPolicy retryPolicy, Consumer<WebhookMessage> work) {
		return processor(name, retryPolicy, work, 10);
	}

	private WebhookInboxProcessor processor(String name, RetryPolicy retryPolicy, Consumer<WebhookMessage> work,
			int batchSize) {
		WebhookHandler handler = new WebhookHandler() {

			@Override
			public String source() {
				return source;
			}

			@Override
			public void handle(WebhookMessage message) {
				work.accept(message);
			}

		};
		WebhookInboxProcessor processor = new WebhookInboxProcessor(webhookInboxQueue, List.of(handler),
				new QueueWorker.Settings(QueueWorker.newWorkerId(name), Duration.ofMillis(20), batchSize,
						Duration.ofMinutes(1), Duration.ofSeconds(30), retryPolicy, Duration.ofSeconds(10)),
				false);
		processors.add(processor);
		return processor;
	}

	private static RetryPolicy fastRetries() {
		return new RetryPolicy(3, Duration.ZERO, Duration.ZERO, 1.0);
	}

	private void count(WebhookMessage message) {
		processed.computeIfAbsent(message.externalEventId(), id -> new AtomicInteger()).incrementAndGet();
	}

	private WebhookStatus status(UUID messageId) {
		return find(messageId).orElseThrow().status();
	}

	private int rows(String externalEventId) {
		return jdbc.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = :source AND external_event_id = :id")
			.param("source", source)
			.param("id", externalEventId)
			.query(Integer.class)
			.single();
	}

	private int inStatus(WebhookStatus status) {
		return jdbc.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = :source AND status = :status")
			.param("source", source)
			.param("status", status.name())
			.query(Integer.class)
			.single();
	}

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}
