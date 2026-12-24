package com.homeservice.api.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.awaitility.core.ConditionTimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;

/**
 * The fixtures' wait for listeners: it ends when every publication about the records is complete,
 * fails at once, naming the listener, when one failed, and the clean-up runs even when it fails.
 * The publications here are rows written directly, about fresh IDs no listener knows.
 */
@IntegrationTest
class ListenerCompletionIntegrationTest {

	private static final String LISTENER = "test.ListenerCompletionIntegrationTest.listener";

	private static final Duration LONG = Duration.ofSeconds(20);

	@Autowired
	JdbcClient jdbc;

	private final List<UUID> publications = new ArrayList<>();

	@AfterEach
	void deletePublications() {
		this.publications.forEach(id -> this.jdbc.sql("DELETE FROM event_publication WHERE id = :id")
			.param("id", id)
			.update());
	}

	@Test
	void endsWhenEveryPublicationAboutTheRecordsIsComplete() {
		UUID record = UuidV7.next();
		publication(record, "COMPLETED", Instant.parse("2026-12-24T10:00:00Z"));

		assertThatNoException().isThrownBy(() -> ListenerCompletion.awaitFinished(this.jdbc, LONG,
				() -> List.of(record), () -> true));
	}

	@Test
	void failsAtOnceNamingTheListenerWhenAPublicationFailed() {
		UUID record = UuidV7.next();
		publication(record, "FAILED", null);
		long started = System.nanoTime();

		assertThatExceptionOfType(AssertionError.class)
			.isThrownBy(() -> ListenerCompletion.awaitFinished(this.jdbc, LONG, () -> List.of(record), () -> true))
			.withMessageContaining(LISTENER)
			.withMessageContaining("FAILED");
		assertThat(Duration.ofNanos(System.nanoTime() - started)).as("not after the timeout")
			.isLessThan(Duration.ofSeconds(10));
	}

	@Test
	void waitsForAPublicationStillRunning() {
		UUID record = UuidV7.next();
		publication(record, "PROCESSING", null);

		assertThatExceptionOfType(ConditionTimeoutException.class).isThrownBy(() -> ListenerCompletion
			.awaitFinished(this.jdbc, Duration.ofMillis(500), () -> List.of(record), () -> true));
	}

	@Test
	void cleansUpAfterAFailedWaitAndThenRethrows() {
		UUID record = UuidV7.next();
		publication(record, "FAILED", null);
		AtomicBoolean cleanedUp = new AtomicBoolean();

		assertThatExceptionOfType(AssertionError.class).isThrownBy(() -> ListenerCompletion.thenCleanUp(
				() -> ListenerCompletion.awaitFinished(this.jdbc, LONG, () -> List.of(record), () -> true),
				() -> cleanedUp.set(true)));
		assertThat(cleanedUp).isTrue();
	}

	private void publication(UUID record, String status, @Nullable Instant completedAt) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date,
				                               completion_date, status, completion_attempts)
				VALUES (:id, :listener, 'test.Event', :event, :published, :completed, :status, 1)
				""")
			.param("id", id)
			.param("listener", LISTENER)
			.param("event", "{\"recordId\":\"" + record + "\"}")
			.param("published", Timestamp.from(Instant.parse("2026-12-24T09:00:00Z")))
			.param("completed", completedAt == null ? null : Timestamp.from(completedAt))
			.param("status", status)
			.update();
		this.publications.add(id);
	}

}
