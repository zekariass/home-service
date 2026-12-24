package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.UGANDA;
import static com.homeservice.api.billing.BillingFixtures.UGANDA_VISIT_PRICE;
import static com.homeservice.api.billing.BillingFixtures.inUganda;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Billing in UGX, a currency without decimals (Design §15.11: money tests cover every configured
 * currency, including 0-decimal UGX), through the seeded Uganda market and its own number series.
 */
@IntegrationTest
class UgandaBillingIntegrationTest {

	static final Instant NOW = Instant.parse("2029-04-02T06:00:00Z");

	@Autowired
	AgreementService agreements;

	@Autowired
	BillingService billing;

	@Autowired
	InvoiceService invoices;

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
		this.order = this.fixtures.oneTimeOrderInUganda(LocalDate.of(2029, 4, 12));
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aUgandanOrderIsInvoicedInUgxFromUgandasOwnSeries() {
		long next = nextNumber("INVOICE");

		inUganda(() -> this.billing.startBilling(this.order.id(), "customer-app"));

		InvoiceView invoice = onlyInvoice();
		assertThat(invoice.total()).isEqualTo(UGANDA_VISIT_PRICE);
		assertThat(invoice.total().amount().stripTrailingZeros().scale()).isLessThanOrEqualTo(0);
		assertThat(invoice.number()).isEqualTo("INV-%06d".formatted(next));
		assertThat(nextNumber("INVOICE")).isEqualTo(next + 1);
	}

	@Test
	void ugxPaymentsAreAllocatedInWholeShillings() {
		inUganda(() -> this.billing.startBilling(this.order.id(), "customer-app"));
		InvoiceView invoice = onlyInvoice();

		assertThatThrownBy(() -> inUganda(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("50000.5", "UGX")), GATEWAY,
				"fake-gateway")))
			.isInstanceOf(ArithmeticException.class);
		inUganda(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("50000", "UGX")), GATEWAY, "fake-gateway"));
		assertThat(get(invoice).status()).isEqualTo(InvoiceStatus.PARTLY_PAID);
		assertThat(get(invoice).balance()).isEqualTo(Money.of("35000", "UGX"));

		inUganda(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("35000", "UGX")), GATEWAY, "fake-gateway"));
		assertThat(get(invoice).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(get(invoice).balance().isZero()).isTrue();
	}

	@Test
	void ugxCreditNotesAreWholeShillingsFromUgandasCreditNoteSeries() {
		InvoiceView draft = inUganda(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.LATE_CANCELLATION_FEE, Money.of("85000", "UGX"))), STAFF,
				"admin-console"));
		InvoiceView invoice = inUganda(() -> this.invoices.issue(draft.id(), STAFF, "admin-console"));
		long next = nextNumber("CREDIT_NOTE");

		assertThatThrownBy(() -> inUganda(() -> this.invoices.issueCreditNote(invoice.id(), CreditNoteReason.GOODWILL,
				Money.of("85000.5", "UGX"), STAFF, "admin-console")))
			.isInstanceOf(ArithmeticException.class);
		CreditNoteView note = inUganda(() -> this.invoices.issueCreditNote(invoice.id(), CreditNoteReason.GOODWILL,
				Money.of("10000", "UGX"), STAFF, "admin-console"));

		assertThat(note.number()).isEqualTo("CN-%06d".formatted(next));
		assertThat(get(invoice).balance()).isEqualTo(Money.of("75000", "UGX"));
		// A line finer than a shilling is refused before anything is stored.
		assertThatThrownBy(() -> inUganda(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("0.5", "UGX"))), STAFF, "admin-console")))
			.isInstanceOf(ArithmeticException.class);
	}

	private long nextNumber(String series) {
		return this.jdbc.sql("SELECT next_number FROM billing_number_series WHERE market_id = :m AND series = :s")
			.param("m", UGANDA)
			.param("s", series)
			.query(Long.class)
			.single();
	}

	private InvoiceView onlyInvoice() {
		List<InvoiceView> found = inUganda(() -> this.invoices.findByAgreement(this.order.id()));
		assertThat(found).hasSize(1);
		return found.getFirst();
	}

	private InvoiceView get(InvoiceView invoice) {
		return inUganda(() -> this.invoices.get(invoice.id()));
	}

}
