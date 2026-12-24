package com.homeservice.api.shared.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;

/** Idempotent consumers (Design §15.8): a redelivered event's side effects run once. */
@IntegrationTest
class ProcessedEventsIntegrationTest {

	@Autowired
	ProcessedEvents processedEvents;

	@Autowired
	PlatformTransactionManager transactionManager;

	private final AtomicInteger sideEffects = new AtomicInteger();

	@Test
	void redeliveryToTheSameConsumerIsSkipped() {
		UUID eventId = UUID.randomUUID();

		boolean first = inTransaction(() -> processedEvents.processOnce("test.consumer-a", eventId,
				sideEffects::incrementAndGet));
		boolean second = inTransaction(() -> processedEvents.processOnce("test.consumer-a", eventId,
				sideEffects::incrementAndGet));

		assertThat(first).isTrue();
		assertThat(second).isFalse();
		assertThat(sideEffects).hasValue(1);
		assertThat(processedEvents.isProcessed("test.consumer-a", eventId)).isTrue();
	}

	@Test
	void eachConsumerProcessesTheEventOnce() {
		UUID eventId = UUID.randomUUID();

		inTransaction(() -> processedEvents.processOnce("test.consumer-a", eventId, sideEffects::incrementAndGet));
		inTransaction(() -> processedEvents.processOnce("test.consumer-b", eventId, sideEffects::incrementAndGet));

		assertThat(sideEffects).hasValue(2);
	}

	@Test
	void sideEffectsThatFailAreNotRecordedAndRunAgainOnRedelivery() {
		UUID eventId = UUID.randomUUID();

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> inTransaction(
				() -> processedEvents.processOnce("test.consumer-a", eventId, () -> {
					sideEffects.incrementAndGet();
					throw new IllegalStateException("simulated failure");
				})));
		assertThat(processedEvents.isProcessed("test.consumer-a", eventId)).isFalse();

		boolean retried = inTransaction(() -> processedEvents.processOnce("test.consumer-a", eventId,
				sideEffects::incrementAndGet));

		assertThat(retried).isTrue();
		assertThat(sideEffects).hasValue(2);
	}

	@Test
	void simultaneousDeliveriesRunTheSideEffectsOnce() throws Exception {
		UUID eventId = UUID.randomUUID();
		int deliveries = 6;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(deliveries);
		try {
			List<Future<Boolean>> results = new ArrayList<>();
			for (int i = 0; i < deliveries; i++) {
				results.add(pool.submit(() -> {
					start.await();
					return inTransaction(() -> processedEvents.processOnce("test.consumer-a", eventId, () -> {
						sideEffects.incrementAndGet();
						pause(50);
					}));
				}));
			}
			start.countDown();
			int ran = 0;
			for (Future<Boolean> result : results) {
				ran += result.get(20, TimeUnit.SECONDS) ? 1 : 0;
			}
			assertThat(ran).isEqualTo(1);
			assertThat(sideEffects).hasValue(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void requiresTheConsumersTransaction() {
		assertThatExceptionOfType(IllegalTransactionStateException.class).isThrownBy(
				() -> processedEvents.processOnce("test.consumer-a", UUID.randomUUID(), sideEffects::incrementAndGet));
		assertThat(sideEffects).hasValue(0);
	}

	private <T> T inTransaction(java.util.function.Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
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
