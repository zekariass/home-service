package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ETHIOPIA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * The occurrence lock assignment takes for its staffing decisions ({@link AgreementService#lockForStaffing}
 * and {@link AgreementService#markAssigned}): it reads the row as committed under the lock, a
 * concurrent change waits for it, and the ASSIGNED lock is written at once.
 */
@IntegrationTest
class OccurrenceStaffingLockIntegrationTest {

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	@Autowired
	AgreementService agreements;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	PlatformTransactionManager transactionManager;

	SchedulingFixtures fixtures;

	UUID occurrence;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW.minus(Duration.ofDays(1)));
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		String policyKey = SchedulingFixtures.freshPolicyKey();
		this.fixtures.publishIllustrativePolicies(policyKey);
		this.clock.fixAt(NOW);
		AgreementView order = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.oneTimeOrder(policyKey, LocalDate.of(2028, 9, 20), LocalTime.of(10, 0)), CUSTOMER,
				"customer-app")));
		this.occurrence = inEthiopia(() -> this.agreements.occurrences(order.id())).getFirst().id();
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void theLockNeedsTheCallersTransaction() {
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.lockForStaffing(this.occurrence)));
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.markAssigned(this.occurrence, true)));
	}

	@Test
	void theLockWaitsForAConcurrentChangeAndReadsItsOutcome() throws Exception {
		CountDownLatch held = new CountDownLatch(1);
		CompletableFuture<Void> cancel = CompletableFuture.runAsync(() -> transaction().executeWithoutResult(status -> {
			this.jdbc.sql("SELECT id FROM occurrences WHERE id = :id FOR UPDATE").param("id", this.occurrence)
				.query(UUID.class).single();
			this.jdbc.sql("UPDATE occurrences SET status = 'CANCELLED' WHERE id = :id").param("id", this.occurrence)
				.update();
			held.countDown();
			sleep(Duration.ofMillis(1500));
		}));
		assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

		long started = System.nanoTime();
		OccurrenceStatus seen = MarketScope.call(ETHIOPIA, () -> transaction().execute(status -> {
			// The persistence context holds the occurrence as it was before the other transaction's change.
			assertThat(this.agreements.occurrence(this.occurrence).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			return this.agreements.lockForStaffing(this.occurrence).status();
		}));

		cancel.get(10, TimeUnit.SECONDS);
		assertThat(Duration.ofNanos(System.nanoTime() - started)).as("waited for the other transaction")
			.isGreaterThan(Duration.ofMillis(1000));
		assertThat(seen).isEqualTo(OccurrenceStatus.CANCELLED);
	}

	@Test
	void theAssignedLockIsWrittenAtOnceAndCleared() {
		MarketScope.run(ETHIOPIA, () -> transaction().executeWithoutResult(status -> {
			this.agreements.lockForStaffing(this.occurrence);
			OccurrenceView assigned = this.agreements.markAssigned(this.occurrence, true);
			assertThat(assigned.locks()).containsExactly(LockReason.ASSIGNED);
			assertThat(assignedRows()).as("flushed in the caller's transaction").isEqualTo(1);
		}));
		assertThat(assignedRows()).isEqualTo(1);

		MarketScope.run(ETHIOPIA, () -> transaction().executeWithoutResult(status -> {
			this.agreements.lockForStaffing(this.occurrence);
			assertThat(this.agreements.markAssigned(this.occurrence, false).locks()).isEmpty();
			assertThat(assignedRows()).isZero();
		}));
		assertThat(assignedRows()).isZero();
	}

	private long assignedRows() {
		return this.jdbc.sql("SELECT count(*) FROM occurrence_locks WHERE occurrence_id = :id AND reason = 'ASSIGNED'")
			.param("id", this.occurrence)
			.query(Long.class)
			.single();
	}

	private TransactionTemplate transaction() {
		return new TransactionTemplate(this.transactionManager);
	}

	private static void sleep(Duration duration) {
		try {
			Thread.sleep(duration);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
