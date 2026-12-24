package com.homeservice.api.administration.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditChainAnchor;
import com.homeservice.api.administration.AuditChainVerification;
import com.homeservice.api.administration.AuditChainVerification.Kind;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.audit.AuditEntryHashing.HashedContent;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The audit log against a real database: chaining, tamper detection, concurrency and redaction.
 * Each test uses its own market, so its chain starts empty.
 */
@IntegrationTest
class AuditLogIntegrationTest {

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	private final UUID marketId = UUID.randomUUID();

	@Test
	void entriesFormAChainThatVerifies() {
		Instant before = this.clock.instant();
		List<AuditEntry> entries = appendThree();

		assertThat(entries).extracting(AuditEntry::sequence).containsExactly(1L, 2L, 3L);
		assertThat(entries).extracting(AuditEntry::chainKey).containsOnly(this.marketId.toString());
		assertThat(entries.get(0).previousHash()).isEqualTo("0".repeat(64));
		assertThat(entries.get(1).previousHash()).isEqualTo(entries.get(0).hash());
		assertThat(entries.get(2).previousHash()).isEqualTo(entries.get(1).hash());
		assertThat(entries).extracting(AuditEntry::hash).doesNotHaveDuplicates().allMatch(h -> h.matches("[0-9a-f]{64}"));
		assertThat(entries.getFirst().occurredAt()).isAfterOrEqualTo(before.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
		assertThat(entries.getFirst().actor()).isEqualTo(Actor.staff("staff-finance-1"));
		assertThat(entries.getFirst().action()).isEqualTo("refund.approved");

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);
		assertThat(verification.valid()).isTrue();
		assertThat(verification.problem()).isNull();
		assertThat(verification.entriesChecked()).isEqualTo(3);
		assertThat(verification.headHash()).isEqualTo(entries.getLast().hash());
	}

	@Test
	void anEmptyChainIsValid() {
		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);

		assertThat(verification.valid()).isTrue();
		assertThat(verification.entriesChecked()).isZero();
		assertThat(verification.headHash()).isNull();
		assertThat(verification.anchor()).isNull();
	}

	@Test
	void verificationDetectsAModifiedEntry() {
		appendThree();

		tamper("update audit_log set details = '{\"amount\":1000.00}' where chain_key = :chain and chain_seq = 2");

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);
		assertThat(verification.valid()).isFalse();
		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.CONTENT_MODIFIED);
			assertThat(problem.sequence()).isEqualTo(2);
			assertThat(problem.description()).isEqualTo("Entry 2 was modified: its content no longer matches its hash");
		});
	}

	@Test
	void verificationDetectsAModifiedEntryWhoseHashWasRecomputed() {
		List<AuditEntry> entries = appendThree();
		AuditEntry second = entries.get(1);
		String forgedDetails = "{\"amount\":1000.00}";
		String forgedHash = AuditEntryHashing.hash(new HashedContent(second.chainKey(), second.sequence(),
				second.previousHash(), second.occurredAt(), second.actor().type().name(), second.actor().id(),
				second.action(), second.targetType(), second.targetId(), second.marketId(), forgedDetails,
				second.correlationId()));

		tamper("update audit_log set details = cast('" + forgedDetails + "' as json), entry_hash = '" + forgedHash
				+ "' where chain_key = :chain and chain_seq = 2");

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);
		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.BROKEN_LINK);
			assertThat(problem.sequence()).isEqualTo(3);
		});
	}

	@Test
	void verificationDetectsADeletedEntry() {
		appendThree();

		tamper("delete from audit_log where chain_key = :chain and chain_seq = 2");

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);
		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.MISSING_ENTRY);
			assertThat(problem.sequence()).isEqualTo(2);
			assertThat(problem.description()).isEqualTo("Entry 2 is missing: the chain goes from entry 1 to entry 3");
		});
	}

	@Test
	void verificationDetectsADeletedFirstEntry() {
		appendThree();

		tamper("delete from audit_log where chain_key = :chain and chain_seq = 1");

		assertThat(this.auditLog.verifyChain(this.marketId).problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.MISSING_ENTRY);
			assertThat(problem.sequence()).isEqualTo(1);
		});
	}

	@Test
	void truncationIsDetectedOnlyAgainstAnAnchor() {
		appendThree();
		AuditChainAnchor anchor = this.auditLog.verifyChain(this.marketId).anchor();
		assertThat(anchor).isEqualTo(new AuditChainAnchor(3, anchor.hash()));

		tamper("delete from audit_log where chain_key = :chain and chain_seq = 3");

		// The chain alone still verifies: removing the newest entries leaves no trace in it.
		assertThat(this.auditLog.verifyChain(this.marketId).valid()).isTrue();
		AuditChainVerification anchored = this.auditLog.verifyChain(this.marketId, anchor);
		assertThat(anchored.valid()).isFalse();
		assertThat(anchored.anchor()).isNull();
		assertThat(anchored.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.TRUNCATED);
			assertThat(problem.sequence()).isEqualTo(3);
			assertThat(problem.description())
				.isEqualTo("The chain ends at entry 2, but the anchor records entry 3: entries were removed from its end");
		});
	}

	@Test
	void aRewrittenAndRehashedChainIsDetectedAgainstAnAnchor() {
		List<AuditEntry> entries = appendThree();
		AuditChainAnchor anchor = this.auditLog.verifyChain(this.marketId).anchor();
		AuditEntry last = entries.getLast();
		String forgedDetails = "{\"amount\":1.00}";
		String forgedHash = AuditEntryHashing.hash(new HashedContent(last.chainKey(), last.sequence(),
				last.previousHash(), last.occurredAt(), last.actor().type().name(), last.actor().id(), last.action(),
				last.targetType(), last.targetId(), last.marketId(), forgedDetails, last.correlationId()));

		tamper("update audit_log set details = cast('" + forgedDetails + "' as json), entry_hash = '" + forgedHash
				+ "' where chain_key = :chain and chain_seq = 3");

		assertThat(this.auditLog.verifyChain(this.marketId).valid()).isTrue();
		assertThat(this.auditLog.verifyChain(this.marketId, anchor).problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.ANCHOR_MISMATCH);
			assertThat(problem.sequence()).isEqualTo(3);
		});
	}

	@Test
	void anIntactChainVerifiesAgainstAnOlderAnchor() {
		appendThree();
		AuditChainAnchor anchor = this.auditLog.verifyChain(this.marketId).anchor();
		inTransaction(() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-4", Map.of())));

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId, anchor);
		assertThat(verification.valid()).isTrue();
		assertThat(verification.anchor()).isNotNull().extracting(AuditChainAnchor::sequence).isEqualTo(4L);
	}

	@Test
	void concurrentAppendsKeepTheChainValid() throws Exception {
		int threads = 8;
		int appendsPerThread = 20;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> results = new ArrayList<>();
		try {
			for (int thread = 0; thread < threads; thread++) {
				int threadNo = thread;
				results.add(executor.submit(() -> {
					start.await();
					for (int i = 0; i < appendsPerThread; i++) {
						int appendNo = i;
						inTransaction(() -> this.auditLog.append(record("payout.batch-approved", "ledger.payout-batch",
								"batch-" + threadNo + "-" + appendNo, Map.of("thread", threadNo, "append", appendNo))));
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> result : results) {
				result.get();
			}
		}
		finally {
			executor.shutdownNow();
		}

		AuditChainVerification verification = this.auditLog.verifyChain(this.marketId);
		assertThat(verification.problem()).isNull();
		assertThat(verification.entriesChecked()).isEqualTo((long) threads * appendsPerThread);
	}

	@Test
	void appendsToDifferentMarketsFormSeparateChains() {
		UUID otherMarket = UUID.randomUUID();
		inTransaction(() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-1", Map.of())));
		AuditEntry other = inTransaction(() -> this.auditLog.append(new AuditRecord(Actor.staff("staff-1"),
				"refund.approved", "billing.refund", "r-2", otherMarket, Map.of())));

		assertThat(other.sequence()).isEqualTo(1);
		assertThat(other.chainKey()).isEqualTo(otherMarket.toString());
		assertThat(this.auditLog.verifyChain(otherMarket).entriesChecked()).isEqualTo(1);
	}

	@Test
	void platformWideActionsUseThePlatformChain() {
		AuditEntry entry = inTransaction(() -> this.auditLog.append(new AuditRecord(Actor.staff("staff-admin-1"),
				"staff.role-granted", "identity.staff-user", "staff-7", null, Map.of("role", "finance"))));

		assertThat(entry.chainKey()).isEqualTo(AuditLog.PLATFORM_CHAIN);
		assertThat(entry.marketId()).isNull();
		assertThat(this.auditLog.entriesFor(null, "identity.staff-user", "staff-7")).containsExactly(entry);
		AuditChainVerification verification = this.auditLog.verifyChain(null);
		assertThat(verification.chainKey()).isEqualTo(AuditLog.PLATFORM_CHAIN);
		assertThat(verification.valid()).isTrue();
	}

	@Test
	void detailsAreRedactedSortedAndKeepDecimalPrecision() {
		AuditEntry entry = inTransaction(() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-9",
				Map.of("password", "not-a-real-password", "amount", new BigDecimal("12.50"), "gateway",
						Map.of("refreshToken", "not-a-real-token", "name", "fake-gateway")))));

		assertThat(entry.details()).isEqualTo(
				"{\"amount\":12.50,\"gateway\":{\"name\":\"fake-gateway\",\"refreshToken\":\"[REDACTED]\"},\"password\":\"[REDACTED]\"}");
		assertThat(this.auditLog.entriesFor(this.marketId, "billing.refund", "r-9")).singleElement()
			.extracting(AuditEntry::details)
			.isEqualTo(entry.details());
		assertThat(this.auditLog.verifyChain(this.marketId).valid()).isTrue();
	}

	@Test
	void theCorrelationIdIsTakenFromTheLoggingContext() {
		MDC.put("correlationId", "audit-correlation-1");
		try {
			AuditEntry entry = inTransaction(
					() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-1", Map.of())));

			assertThat(entry.correlationId()).isEqualTo("audit-correlation-1");
		}
		finally {
			MDC.remove("correlationId");
		}
		assertThat(this.auditLog.verifyChain(this.marketId).valid()).isTrue();
	}

	@Test
	void appendingOutsideATransactionIsRefused() {
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-1", Map.of())));
		assertThat(this.auditLog.verifyChain(this.marketId).entriesChecked()).isZero();
	}

	@Test
	void aRolledBackAppendLeavesNoGap() {
		new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
			this.auditLog.append(record("refund.approved", "billing.refund", "r-1", Map.of()));
			status.setRollbackOnly();
		});
		AuditEntry entry = inTransaction(
				() -> this.auditLog.append(record("refund.approved", "billing.refund", "r-2", Map.of())));

		assertThat(entry.sequence()).isEqualTo(1);
		assertThat(this.auditLog.verifyChain(this.marketId).valid()).isTrue();
	}

	@Test
	void entriesCannotBeChangedOrDeleted() {
		appendThree();

		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("update audit_log set action = 'refund.rejected' where chain_key = :chain")
				.param("chain", this.marketId.toString())
				.update())
			.withMessageContaining("audit_log is append-only: UPDATE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("delete from audit_log where chain_key = :chain")
				.param("chain", this.marketId.toString())
				.update())
			.withMessageContaining("audit_log is append-only: DELETE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("truncate audit_log").update())
			.withMessageContaining("audit_log is append-only: TRUNCATE is not allowed");
		assertThat(this.auditLog.verifyChain(this.marketId).entriesChecked()).isEqualTo(3);
	}

	private List<AuditEntry> appendThree() {
		List<AuditEntry> entries = new ArrayList<>();
		for (String refund : List.of("r-1", "r-2", "r-3")) {
			entries.add(inTransaction(() -> this.auditLog
				.append(record("refund.approved", "billing.refund", refund, Map.of("amount", new BigDecimal("150.00"))))));
		}
		return entries;
	}

	private AuditRecord record(String action, String targetType, String targetId, Map<String, ?> details) {
		return new AuditRecord(Actor.staff("staff-finance-1"), action, targetType, targetId, this.marketId, details);
	}

	/**
	 * Changes the table the way an attacker with database access would: with triggers disabled
	 * for the transaction (the test database user is a superuser).
	 */
	private void tamper(String sql) {
		new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
			this.jdbc.sql("set local session_replication_role = replica").update();
			int changed = this.jdbc.sql(sql).param("chain", this.marketId.toString()).update();
			assertThat(changed).as("rows tampered with").isOne();
		});
	}

	private <T> T inTransaction(Supplier<T> work) {
		return new TransactionTemplate(this.transactionManager).execute(status -> work.get());
	}

}
