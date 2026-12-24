package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Plan P0.26: "Numbering has no gaps under concurrent issuing, proven by a test." Invoices are
 * numbered only when issued, from the market's series, which is locked by the issuing transaction:
 * concurrent issues wait for each other, and one that rolls back gives its number back.
 */
@IntegrationTest
class InvoiceNumberingIntegrationTest {

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final int ISSUERS = 12;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	BillingFixtures fixtures;

	AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
		this.order = this.fixtures.oneTimeOrder(LocalDate.of(2028, 9, 9), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void concurrentIssuesGetConsecutiveNumbersWithNoGapAndNoRepeat() throws Exception {
		List<UUID> drafts = new ArrayList<>();
		for (int i = 0; i < ISSUERS; i++) {
			drafts.add(draft().id());
		}
		long firstFree = nextNumber("INVOICE");
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(ISSUERS);
		List<Future<Boolean>> results = new ArrayList<>();
		try {
			for (int i = 0; i < ISSUERS; i++) {
				UUID draftId = drafts.get(i);
				// Every third issue rolls back after taking its number.
				boolean rollBack = (i % 3 == 2);
				results.add(pool.submit(() -> {
					start.await();
					return inEthiopia(() -> {
						try {
							transaction.executeWithoutResult(status -> {
								this.invoices.issue(draftId, STAFF, "test-suite");
								if (rollBack) {
									throw new RolledBack();
								}
							});
							return true;
						}
						catch (RolledBack expected) {
							return false;
						}
					});
				}));
			}
			start.countDown();
			int committed = 0;
			for (Future<Boolean> result : results) {
				if (result.get(60, TimeUnit.SECONDS)) {
					committed++;
				}
			}
			assertThat(committed).isEqualTo(ISSUERS - ISSUERS / 3);

			List<Long> numbers = drafts.stream()
				.map(id -> inEthiopia(() -> this.invoices.get(id)))
				.filter(invoice -> invoice.number() != null)
				.map(invoice -> Long.parseLong(invoice.number().substring("INV-".length())))
				.sorted()
				.toList();
			assertThat(numbers).containsExactlyElementsOf(
					LongStream.range(firstFree, firstFree + committed).boxed().toList());
			assertThat(nextNumber("INVOICE")).isEqualTo(firstFree + committed);
			assertThat(seriesHasNoGap("INVOICE")).isTrue();
			// The rolled-back ones are still drafts, without a number.
			assertThat(drafts.stream().map(id -> inEthiopia(() -> this.invoices.get(id))).filter(i -> i.number() == null))
				.hasSize(ISSUERS / 3)
				.allSatisfy(invoice -> assertThat(invoice.status()).isEqualTo(InvoiceStatus.DRAFT));
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void numbersAreThePrefixAndAZeroPaddedSequenceAndDraftsHaveNone() {
		InvoiceView draft = draft();
		assertThat(draft.number()).isNull();
		long expected = nextNumber("INVOICE");
		InvoiceView issued = inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "test-suite"));
		assertThat(issued.number()).isEqualTo("INV-%06d".formatted(expected));
		assertThat(issued.status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(issued.issuedAt()).isEqualTo(NOW);
	}

	@Test
	void creditNotesHaveTheirOwnSeries() {
		InvoiceView issued = inEthiopia(() -> this.invoices.issue(draft().id(), STAFF, "test-suite"));
		long invoiceNext = nextNumber("INVOICE");
		long expected = nextNumber("CREDIT_NOTE");
		CreditNoteView note = inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("100.00", "ETB"), STAFF, "admin-console"));
		assertThat(note.number()).isEqualTo("CN-%06d".formatted(expected));
		assertThat(nextNumber("INVOICE")).isEqualTo(invoiceNext);
		assertThat(seriesHasNoGap("CREDIT_NOTE")).isTrue();
	}

	@Test
	void theDatabaseNeverMovesASeriesBack() {
		assertThatThrownBy(() -> this.jdbc
			.sql("UPDATE billing_number_series SET next_number = next_number - 1 WHERE market_id = :market AND series = 'INVOICE'")
			.param("market", ETHIOPIA)
			.update()).hasMessageContaining("cannot go back");
	}

	private InvoiceView draft() {
		return inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("300.00", "ETB"))), STAFF, "admin-console"));
	}

	private long nextNumber(String series) {
		return this.jdbc.sql("SELECT next_number FROM billing_number_series WHERE market_id = :market AND series = :series")
			.param("market", ETHIOPIA)
			.param("series", series)
			.query(Long.class)
			.single();
	}

	/** Every number from 1 up to the series' next one belongs to exactly one issued document. */
	private boolean seriesHasNoGap(String series) {
		String table = series.equals("INVOICE") ? "invoices" : "credit_notes";
		long issued = this.jdbc
			.sql("SELECT count(DISTINCT number_sequence) FROM " + table
					+ " WHERE market_id = :market AND number_sequence IS NOT NULL")
			.param("market", ETHIOPIA)
			.query(Long.class)
			.single();
		long highest = this.jdbc
			.sql("SELECT coalesce(max(number_sequence), 0) FROM " + table + " WHERE market_id = :market")
			.param("market", ETHIOPIA)
			.query(Long.class)
			.single();
		return issued == highest && highest == nextNumber(series) - 1;
	}

	/** Thrown inside the issuing transaction to roll it back. */
	static final class RolledBack extends RuntimeException {

		RolledBack() {
			super("rolled back on purpose");
		}

	}

}
