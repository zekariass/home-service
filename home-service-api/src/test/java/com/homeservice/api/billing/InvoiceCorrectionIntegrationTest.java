package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.CUSTOMER;
import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Plan P0.26: "An invoice is never edited after issue; a credit note reduces it." The service has
 * no way to change an issued invoice, and the database refuses every change but its status and
 * running totals, even from SQL. Credit notes reduce what it owes, are numbered, audited and
 * append-only.
 */
@IntegrationTest
class InvoiceCorrectionIntegrationTest {

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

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
	void theDatabaseRefusesToEditAnIssuedInvoice() {
		InvoiceView issued = issued("600.00");
		for (String change : List.of("total_amount = 1", "number = 'INV-X'", "due_at = due_at + interval '1 day'",
				"payer_customer_id = '" + UuidV7.next() + "'", "agreement_id = '" + UuidV7.next() + "'")) {
			assertThatThrownBy(() -> update("UPDATE invoices SET " + change + " WHERE id = :id", issued.id()))
				.as(change)
				.hasMessageContaining("is never edited");
		}
		assertThatThrownBy(() -> update("DELETE FROM invoices WHERE id = :id", issued.id()))
			.hasMessageContaining("never deleted");
		assertThatThrownBy(() -> update("UPDATE invoice_lines SET unit_amount = 1, amount = 1 WHERE invoice_id = :id",
				issued.id()))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> update("DELETE FROM invoice_lines WHERE invoice_id = :id", issued.id()))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> update("""
				INSERT INTO invoice_lines (id, market_id, invoice_id, line_number, item, quantity, unit_amount,
				    unit_currency, amount, amount_currency, version, created_at, updated_at)
				VALUES (gen_random_uuid(), '%s', :id, 2, 'OVERTIME', 1, 10, 'ETB', 10, 'ETB', 0, now(), now())
				""".formatted(ETHIOPIA), issued.id()))
			.hasMessageContaining("lines cannot be added");
		assertThat(inEthiopia(() -> this.invoices.get(issued.id()))).usingRecursiveComparison()
			.ignoringFields("version")
			.isEqualTo(issued);
	}

	@Test
	void aCreditNoteReducesWhatTheInvoiceOwesWithoutChangingTheInvoice() {
		InvoiceView issued = issued("600.00");
		long expectedNumber = this.jdbc
			.sql("SELECT next_number FROM billing_number_series WHERE market_id = :m AND series = 'CREDIT_NOTE'")
			.param("m", ETHIOPIA)
			.query(Long.class)
			.single();

		CreditNoteView note = inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("150.00", "ETB"), STAFF, "admin-console"));

		InvoiceView after = inEthiopia(() -> this.invoices.get(issued.id()));
		assertThat(after.total()).isEqualTo(issued.total());
		assertThat(after.number()).isEqualTo(issued.number());
		assertThat(after.lines()).isEqualTo(issued.lines());
		assertThat(after.dueAt()).isEqualTo(issued.dueAt());
		assertThat(after.credited()).isEqualTo(Money.of("150.00", "ETB"));
		assertThat(after.balance()).isEqualTo(Money.of("450.00", "ETB"));
		assertThat(after.status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(note.number()).isEqualTo("CN-%06d".formatted(expectedNumber));
		assertThat(inEthiopia(() -> this.invoices.creditNotes(issued.id()))).containsExactly(note);

		List<AuditEntry> audited = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, BillingRecords.CREDIT_NOTE, note.id().toString()));
		assertThat(audited).singleElement().satisfies(entry -> assertThat(entry.action()).isEqualTo("billing.credit-note.issued"));
		assertThatThrownBy(() -> update("UPDATE credit_notes SET amount = 1 WHERE invoice_id = :id", issued.id()))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> update("DELETE FROM credit_notes WHERE invoice_id = :id", issued.id()))
			.hasMessageContaining("append-only");
		assertThatThrownBy(() -> update("UPDATE invoices SET credited_amount = 0 WHERE id = :id", issued.id()))
			.hasMessageContaining("never taken back");
	}

	@Test
	void anUnpaidInvoiceCreditedInFullIsVoidAndItsTimersAreCancelled() {
		InvoiceView issued = issued("600.00");
		inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.CORRECTION,
				Money.of("600.00", "ETB"), STAFF, "admin-console"));
		InvoiceView after = inEthiopia(() -> this.invoices.get(issued.id()));
		assertThat(after.status()).isEqualTo(InvoiceStatus.VOID);
		assertThat(after.balance().isZero()).isTrue();
		assertThat(after.number()).isEqualTo(issued.number());
		assertThat(scheduledTimers(issued.id())).isZero();
	}

	@Test
	void aPartlyPaidInvoiceSettledByACreditNoteIsPaid() {
		InvoiceView issued = issued("600.00");
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), issued.id(), Money.of("400.00", "ETB")), GATEWAY, "fake-gateway"));
		inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("200.00", "ETB"), STAFF, "admin-console"));
		assertThat(inEthiopia(() -> this.invoices.get(issued.id())).status()).isEqualTo(InvoiceStatus.PAID);
	}

	@Test
	void aCreditNoteOnAPaidInvoiceLeavesMoneyOwedBack() {
		InvoiceView issued = issued("600.00");
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), issued.id(), Money.of("600.00", "ETB")), GATEWAY, "fake-gateway"));
		inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.PARTIAL_REFUND,
				Money.of("100.00", "ETB"), STAFF, "admin-console"));
		InvoiceView after = inEthiopia(() -> this.invoices.get(issued.id()));
		assertThat(after.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(after.balance()).isEqualTo(Money.of("-100.00", "ETB"));
	}

	@Test
	void creditNotesNeverAddUpToMoreThanTheInvoice() {
		InvoiceView issued = issued("600.00");
		inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("500.00", "ETB"), STAFF, "admin-console"));
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("100.01", "ETB"), STAFF, "admin-console")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.CREDIT_EXCEEDS_INVOICE));
	}

	@Test
	void aDraftTakesNoCreditNoteAndACustomerIssuesNone() {
		InvoiceView draft = draft("600.00");
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.issueCreditNote(draft.id(), CreditNoteReason.GOODWILL,
				Money.of("1.00", "ETB"), STAFF, "admin-console")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.CREDIT_NOTE_NOT_ACCEPTED));
		InvoiceView issued = issued("600.00");
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("1.00", "ETB"), CUSTOMER, "customer-app")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED));
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.issueCreditNote(issued.id(), CreditNoteReason.GOODWILL,
				Money.of("1.005", "ETB"), STAFF, "admin-console")))
			.isInstanceOf(ArithmeticException.class);
	}

	@Test
	void aDiscardedDraftIsVoidWithoutANumber() {
		InvoiceView draft = draft("600.00");
		InvoiceView discarded = inEthiopia(() -> this.invoices.discard(draft.id(), STAFF, "admin-console", "not needed"));
		assertThat(discarded.status()).isEqualTo(InvoiceStatus.VOID);
		assertThat(discarded.number()).isNull();
	}

	private InvoiceView draft(String amount) {
		return inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of(amount, "ETB"))),
				STAFF, "admin-console"));
	}

	private InvoiceView issued(String amount) {
		InvoiceView draft = draft(amount);
		return inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "admin-console"));
	}

	private int update(String sql, UUID invoiceId) {
		return this.jdbc.sql(sql).param("id", invoiceId).update();
	}

	private long scheduledTimers(UUID invoiceId) {
		return this.jdbc.sql("SELECT count(*) FROM shared_timer WHERE target_id = :id AND status = 'SCHEDULED'")
			.param("id", invoiceId)
			.query(Long.class)
			.single();
	}

}
