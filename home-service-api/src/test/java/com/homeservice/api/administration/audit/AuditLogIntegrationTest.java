package com.homeservice.api.administration.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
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
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The audit log against a real database: chaining, tamper detection, anchors, concurrency,
 * market scope and redaction.
 * <p>
 * The tests share the seeded markets' chains, and the log is append-only, so nothing is deleted
 * afterwards (AGENTS.md section 6). Assertions are relative to the chain's head when a test
 * starts, every test uses fresh target IDs, and tampering happens inside a transaction that also
 * verifies and then rolls back, so the shared chains stay intact for the other tests.
 */
@IntegrationTest
class AuditLogIntegrationTest {

	/** The seeded Ethiopia and Uganda markets (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final Actor FINANCE = Actor.staff("staff-finance-1");

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	Clock clock;

	@Test
	void entriesFormAChainThatVerifies() {
		AuditChainVerification start = verify(ETHIOPIA);
		Instant before = this.clock.instant();

		List<AuditEntry> entries = appendThree();

		long first = start.entriesChecked() + 1;
		assertThat(entries).extracting(AuditEntry::sequence).containsExactly(first, first + 1, first + 2);
		assertThat(entries).extracting(AuditEntry::chainKey).containsOnly(ETHIOPIA.toString());
		assertThat(entries).extracting(AuditEntry::id).allMatch(UuidV7::isVersion7);
		assertThat(entries.get(0).previousHash())
			.isEqualTo((start.headHash() != null) ? start.headHash() : "0".repeat(64));
		assertThat(entries.get(1).previousHash()).isEqualTo(entries.get(0).hash());
		assertThat(entries.get(2).previousHash()).isEqualTo(entries.get(1).hash());
		assertThat(entries).extracting(AuditEntry::hash).doesNotHaveDuplicates().allMatch(h -> h.matches("[0-9a-f]{64}"));
		assertThat(entries.getFirst().occurredAt()).isAfterOrEqualTo(before.truncatedTo(ChronoUnit.MICROS));
		assertThat(entries.getFirst().actor()).isEqualTo(FINANCE);
		assertThat(entries.getFirst().action()).isEqualTo("refund.approved");

		AuditChainVerification verification = verify(ETHIOPIA);
		assertThat(verification.valid()).isTrue();
		assertThat(verification.problem()).isNull();
		assertThat(verification.entriesChecked()).isEqualTo(start.entriesChecked() + 3);
		assertThat(verification.headHash()).isEqualTo(entries.getLast().hash());
		assertThat(verification.anchor()).isEqualTo(new AuditChainAnchor(entries.getLast().sequence(),
				entries.getLast().hash()));
	}

	@Test
	void verificationDetectsAModifiedEntry() {
		AuditEntry second = appendThree().get(1);

		AuditChainVerification verification = tampered(
				"update audit_log set details = '{\"amount\":1000.00}' where chain_key = :chain and chain_seq = :seq",
				second.sequence(), log -> log.verifyChain(ETHIOPIA));

		assertThat(verification.valid()).isFalse();
		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.CONTENT_MODIFIED);
			assertThat(problem.sequence()).isEqualTo(second.sequence());
			assertThat(problem.description())
				.isEqualTo("Entry %d was modified: its content no longer matches its hash", second.sequence());
		});
		assertThat(verify(ETHIOPIA).valid()).as("the tampering was rolled back").isTrue();
	}

	@Test
	void verificationDetectsAModifiedEntryWhoseHashWasRecomputed() {
		List<AuditEntry> entries = appendThree();
		AuditEntry second = entries.get(1);
		String forgedDetails = "{\"amount\":1000.00}";
		String forgedHash = rehash(second, forgedDetails);

		AuditChainVerification verification = tampered("update audit_log set details = cast('" + forgedDetails
				+ "' as json), entry_hash = '" + forgedHash + "' where chain_key = :chain and chain_seq = :seq",
				second.sequence(), log -> log.verifyChain(ETHIOPIA));

		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.BROKEN_LINK);
			assertThat(problem.sequence()).isEqualTo(entries.get(2).sequence());
		});
	}

	@Test
	void verificationDetectsADeletedEntry() {
		AuditEntry second = appendThree().get(1);

		AuditChainVerification verification = tampered(
				"delete from audit_log where chain_key = :chain and chain_seq = :seq", second.sequence(),
				log -> log.verifyChain(ETHIOPIA));

		long n = second.sequence();
		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.MISSING_ENTRY);
			assertThat(problem.sequence()).isEqualTo(n);
			assertThat(problem.description())
				.isEqualTo("Entry %d is missing: the chain goes from entry %d to entry %d", n, n - 1, n + 1);
		});
	}

	@Test
	void verificationDetectsADeletedFirstEntry() {
		appendThree();

		AuditChainVerification verification = tampered(
				"delete from audit_log where chain_key = :chain and chain_seq = :seq", 1,
				log -> log.verifyChain(ETHIOPIA));

		assertThat(verification.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.MISSING_ENTRY);
			assertThat(problem.sequence()).isEqualTo(1);
		});
	}

	@Test
	void truncationIsDetectedOnlyAgainstAnAnchor() {
		AuditEntry last = appendThree().getLast();
		AuditChainAnchor anchor = verify(ETHIOPIA).anchor();
		assertThat(anchor).isEqualTo(new AuditChainAnchor(last.sequence(), last.hash()));

		List<AuditChainVerification> verifications = tampered(
				"delete from audit_log where chain_key = :chain and chain_seq = :seq", last.sequence(),
				log -> List.of(log.verifyChain(ETHIOPIA), log.verifyChain(ETHIOPIA, anchor)));

		// The chain alone still verifies: removing the newest entries leaves no trace in it.
		assertThat(verifications.get(0).valid()).isTrue();
		AuditChainVerification anchored = verifications.get(1);
		assertThat(anchored.valid()).isFalse();
		assertThat(anchored.anchor()).isNull();
		long n = last.sequence();
		assertThat(anchored.problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.TRUNCATED);
			assertThat(problem.sequence()).isEqualTo(n);
			assertThat(problem.description()).isEqualTo(
					"The chain ends at entry %d, but the anchor records entry %d: entries were removed from its end", n - 1,
					n);
		});
	}

	@Test
	void aRewrittenAndRehashedChainIsDetectedAgainstAnAnchor() {
		AuditEntry last = appendThree().getLast();
		AuditChainAnchor anchor = verify(ETHIOPIA).anchor();
		String forgedDetails = "{\"amount\":1.00}";

		List<AuditChainVerification> verifications = tampered("update audit_log set details = cast('" + forgedDetails
				+ "' as json), entry_hash = '" + rehash(last, forgedDetails)
				+ "' where chain_key = :chain and chain_seq = :seq", last.sequence(),
				log -> List.of(log.verifyChain(ETHIOPIA), log.verifyChain(ETHIOPIA, anchor)));

		assertThat(verifications.get(0).valid()).isTrue();
		assertThat(verifications.get(1).problem()).isNotNull().satisfies(problem -> {
			assertThat(problem.kind()).isEqualTo(Kind.ANCHOR_MISMATCH);
			assertThat(problem.sequence()).isEqualTo(last.sequence());
		});
	}

	@Test
	void anIntactChainVerifiesAgainstAnOlderAnchor() {
		appendThree();
		AuditChainAnchor anchor = verify(ETHIOPIA).anchor();
		append(record("refund.approved", "billing.refund", target(), Map.of()));

		AuditChainVerification verification = MarketScope.call(ETHIOPIA,
				() -> this.auditLog.verifyChain(ETHIOPIA, anchor));
		assertThat(verification.valid()).isTrue();
		assertThat(verification.anchor()).isNotNull()
			.extracting(AuditChainAnchor::sequence)
			.isEqualTo(anchor.sequence() + 1);
	}

	@Test
	void concurrentAppendsKeepTheChainValid() throws Exception {
		long start = verify(ETHIOPIA).entriesChecked();
		int threads = 8;
		int appendsPerThread = 20;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<?>> results = new ArrayList<>();
		try {
			for (int thread = 0; thread < threads; thread++) {
				int threadNo = thread;
				results.add(executor.submit(() -> {
					go.await();
					for (int i = 0; i < appendsPerThread; i++) {
						// Each thread enters the market scope itself: scopes are not inherited.
						append(record("payout.batch-approved", "ledger.payout-batch", target(),
								Map.of("thread", threadNo, "append", i)));
					}
					return null;
				}));
			}
			go.countDown();
			for (Future<?> result : results) {
				result.get();
			}
		}
		finally {
			executor.shutdownNow();
		}

		AuditChainVerification verification = verify(ETHIOPIA);
		assertThat(verification.problem()).isNull();
		assertThat(verification.entriesChecked()).isEqualTo(start + (long) threads * appendsPerThread);
	}

	@Test
	void appendsToDifferentMarketsFormSeparateChains() {
		AuditChainVerification ethiopiaStart = verify(ETHIOPIA);
		AuditChainVerification ugandaStart = verify(UGANDA);

		append(record("refund.approved", "billing.refund", target(), Map.of()));
		AuditEntry uganda = inScope(UGANDA, () -> this.auditLog
			.append(new AuditRecord(FINANCE, "refund.approved", "billing.refund", target(), UGANDA, Map.of())));

		assertThat(uganda.chainKey()).isEqualTo(UGANDA.toString());
		assertThat(uganda.sequence()).isEqualTo(ugandaStart.entriesChecked() + 1);
		assertThat(verify(UGANDA).entriesChecked()).isEqualTo(ugandaStart.entriesChecked() + 1);
		assertThat(verify(ETHIOPIA).entriesChecked()).isEqualTo(ethiopiaStart.entriesChecked() + 1);
		assertThat(verify(UGANDA).valid()).isTrue();
	}

	@Test
	void platformWideActionsUseThePlatformChainWithOrWithoutAMarketScope() {
		String staffUser = target();
		AuditEntry withoutScope = new TransactionTemplate(this.transactionManager)
			.execute(status -> this.auditLog.append(new AuditRecord(Actor.staff("staff-admin-1"), "staff.role-granted",
					"identity.staff-user", staffUser, null, Map.of("role", "finance"))));
		AuditEntry inScope = inScope(ETHIOPIA, () -> this.auditLog.append(new AuditRecord(Actor.staff("staff-admin-1"),
				"staff.role-revoked", "identity.staff-user", staffUser, null, Map.of("role", "finance"))));

		assertThat(withoutScope.chainKey()).isEqualTo(AuditLog.PLATFORM_CHAIN);
		assertThat(withoutScope.marketId()).isNull();
		assertThat(inScope.sequence()).isEqualTo(withoutScope.sequence() + 1);
		assertThat(this.auditLog.entriesFor(null, "identity.staff-user", staffUser)).containsExactly(withoutScope,
				inScope);
		AuditChainVerification verification = this.auditLog.verifyChain(null);
		assertThat(verification.chainKey()).isEqualTo(AuditLog.PLATFORM_CHAIN);
		assertThat(verification.valid()).isTrue();
	}

	@Test
	void marketEntriesNeedTheirMarketsScope() {
		long start = verify(ETHIOPIA).entriesChecked();
		AuditRecord record = record("refund.approved", "billing.refund", target(), Map.of());

		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(
				() -> new TransactionTemplate(this.transactionManager).execute(status -> this.auditLog.append(record)));
		assertThatIllegalStateException().isThrownBy(() -> inScope(UGANDA, () -> this.auditLog.append(record)))
			.withMessage("Market %s is not the current market %s: enter its MarketScope before the transaction starts",
					ETHIOPIA, UGANDA);
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.auditLog.verifyChain(ETHIOPIA));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.auditLog.entriesFor(ETHIOPIA, "billing.refund", record.targetId()));
		assertThat(verify(ETHIOPIA).entriesChecked()).isEqualTo(start);
	}

	@Test
	void detailsAreRedactedSortedAndKeepDecimalPrecision() {
		String refund = target();
		AuditEntry entry = append(record("refund.approved", "billing.refund", refund,
				Map.of("password", "not-a-real-password", "amount", new BigDecimal("12.50"), "gateway",
						Map.of("refreshToken", "not-a-real-token", "name", "fake-gateway"))));

		assertThat(entry.details()).isEqualTo(
				"{\"amount\":12.50,\"gateway\":{\"name\":\"fake-gateway\",\"refreshToken\":\"[REDACTED]\"},\"password\":\"[REDACTED]\"}");
		assertThat(MarketScope.call(ETHIOPIA, () -> this.auditLog.entriesFor(ETHIOPIA, "billing.refund", refund)))
			.singleElement()
			.extracting(AuditEntry::details)
			.isEqualTo(entry.details());
		assertThat(verify(ETHIOPIA).valid()).isTrue();
	}

	@Test
	void theCorrelationIdIsTakenFromTheLoggingContext() {
		MDC.put("correlationId", "audit-correlation-1");
		try {
			AuditEntry entry = append(record("refund.approved", "billing.refund", target(), Map.of()));

			assertThat(entry.correlationId()).isEqualTo("audit-correlation-1");
		}
		finally {
			MDC.remove("correlationId");
		}
		assertThat(verify(ETHIOPIA).valid()).isTrue();
	}

	@Test
	void appendingOutsideATransactionIsRefused() {
		long start = verify(ETHIOPIA).entriesChecked();

		assertThatExceptionOfType(IllegalTransactionStateException.class).isThrownBy(() -> MarketScope.run(ETHIOPIA,
				() -> this.auditLog.append(record("refund.approved", "billing.refund", target(), Map.of()))));
		assertThat(verify(ETHIOPIA).entriesChecked()).isEqualTo(start);
	}

	@Test
	void aRolledBackAppendLeavesNoGap() {
		long start = verify(ETHIOPIA).entriesChecked();
		MarketScope.run(ETHIOPIA, () -> new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
			this.auditLog.append(record("refund.approved", "billing.refund", target(), Map.of()));
			status.setRollbackOnly();
		}));

		AuditEntry entry = append(record("refund.approved", "billing.refund", target(), Map.of()));

		assertThat(entry.sequence()).isEqualTo(start + 1);
		assertThat(verify(ETHIOPIA).valid()).isTrue();
	}

	@Test
	void entriesCannotBeChangedOrDeleted() {
		String refund = target();
		append(record("refund.approved", "billing.refund", refund, Map.of()));

		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("update audit_log set action = 'refund.rejected' where target_id = :target")
				.param("target", refund)
				.update())
			.withMessageContaining("audit_log is append-only: UPDATE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("delete from audit_log where target_id = :target")
				.param("target", refund)
				.update())
			.withMessageContaining("audit_log is append-only: DELETE is not allowed");
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql("truncate audit_log").update())
			.withMessageContaining("audit_log is append-only: TRUNCATE is not allowed");
		assertThat(MarketScope.call(ETHIOPIA, () -> this.auditLog.entriesFor(ETHIOPIA, "billing.refund", refund)))
			.singleElement()
			.extracting(AuditEntry::action)
			.isEqualTo("refund.approved");
	}

	private List<AuditEntry> appendThree() {
		List<AuditEntry> entries = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			entries.add(append(
					record("refund.approved", "billing.refund", target(), Map.of("amount", new BigDecimal("150.00")))));
		}
		return entries;
	}

	private AuditEntry append(AuditRecord record) {
		return inScope(ETHIOPIA, () -> this.auditLog.append(record));
	}

	private AuditChainVerification verify(UUID marketId) {
		return MarketScope.call(marketId, () -> this.auditLog.verifyChain(marketId));
	}

	private static AuditRecord record(String action, String targetType, String targetId, Map<String, ?> details) {
		return new AuditRecord(FINANCE, action, targetType, targetId, ETHIOPIA, details);
	}

	/** A fresh target ID, so a test only ever finds its own entries. */
	private static String target() {
		return "test-" + UuidV7.next();
	}

	private static String rehash(AuditEntry entry, String details) {
		return AuditEntryHashing.hash(new HashedContent(entry.chainKey(), entry.sequence(), entry.previousHash(),
				entry.occurredAt(), entry.actor().type().name(), entry.actor().id(), entry.action(), entry.targetType(),
				entry.targetId(), entry.marketId(), details, entry.correlationId()));
	}

	/** Enters the market scope, then runs {@code work} in a transaction (AGENTS.md section 6). */
	private <T> T inScope(UUID marketId, Supplier<T> work) {
		return MarketScope.call(marketId,
				() -> new TransactionTemplate(this.transactionManager).execute(status -> work.get()));
	}

	/**
	 * Changes the Ethiopia chain the way an attacker with database access would (triggers disabled;
	 * the test database user is a superuser), checks it with {@code check} in the same
	 * transaction, and rolls everything back, so the shared chain is unchanged afterwards.
	 */
	private <T> T tampered(String sql, long sequence, Function<AuditLog, T> check) {
		return MarketScope.call(ETHIOPIA, () -> new TransactionTemplate(this.transactionManager).execute(status -> {
			this.jdbc.sql("set local session_replication_role = replica").update();
			int changed = this.jdbc.sql(sql).param("chain", ETHIOPIA.toString()).param("seq", sequence).update();
			assertThat(changed).as("rows tampered with").isOne();
			@Nullable T result = check.apply(this.auditLog);
			status.setRollbackOnly();
			return result;
		}));
	}

}
