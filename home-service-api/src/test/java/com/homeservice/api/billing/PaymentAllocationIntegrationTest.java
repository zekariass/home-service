package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.CUSTOMER;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.OTHER_PAYER;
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
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/** Allocation of one payment across several invoices (Plan P0.26, Design §10.11). */
@IntegrationTest
class PaymentAllocationIntegrationTest {

	static final Instant NOW = Instant.parse("2028-12-04T07:00:00Z");

	@Autowired
	AgreementService agreements;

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
		this.order = this.fixtures.oneTimeOrder(LocalDate.of(2028, 12, 20), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void onePaymentPaysOneInvoiceInFullAndAnotherInPart() {
		InvoiceView first = issued(this.order, "500.00");
		InvoiceView second = issued(this.order, "800.00");
		UUID paymentId = UuidV7.next();

		List<PaymentAllocationView> allocated = inEthiopia(() -> this.invoices.allocatePayment(
				new PaymentToAllocate(paymentId, Money.of("800.00", "ETB"),
						List.of(new PaymentToAllocate.Share(first.id(), Money.of("500.00", "ETB")),
								new PaymentToAllocate.Share(second.id(), Money.of("300.00", "ETB")))),
				GATEWAY, "fake-gateway"));

		assertThat(allocated).hasSize(2).allSatisfy(allocation -> assertThat(allocation.paymentId()).isEqualTo(paymentId));
		InvoiceView paid = get(first.id());
		InvoiceView partly = get(second.id());
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.balance().isZero()).isTrue();
		assertThat(partly.status()).isEqualTo(InvoiceStatus.PARTLY_PAID);
		assertThat(partly.paid()).isEqualTo(Money.of("300.00", "ETB"));
		assertThat(partly.balance()).isEqualTo(Money.of("500.00", "ETB"));
		assertThat(inEthiopia(() -> this.invoices.allocations(second.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.amount()).isEqualTo(Money.of("300.00", "ETB")));
	}

	@Test
	void allocatingThePaymentAgainIsIdempotentAndDifferentSharesAreRefused() {
		InvoiceView invoice = issued(this.order, "500.00");
		PaymentToAllocate payment = PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("200.00", "ETB"));
		List<PaymentAllocationView> first = inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway"));

		assertThat(inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway"))).isEqualTo(first);
		assertThat(get(invoice.id()).paid()).isEqualTo(Money.of("200.00", "ETB"));
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(payment.paymentId(), invoice.id(), Money.of("250.00", "ETB")), GATEWAY,
				"fake-gateway")))
			.isInstanceOfSatisfying(BillingRefusedException.class, refused -> assertThat(refused.reason())
				.isEqualTo(BillingRefusedException.Reason.PAYMENT_ALREADY_ALLOCATED));
	}

	@Test
	void aShareIsNeverMoreThanTheInvoiceStillOwes() {
		InvoiceView invoice = issued(this.order, "500.00");
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("500.01", "ETB")),
				BillingRefusedException.Reason.SHARE_EXCEEDS_BALANCE);
		assertThat(get(invoice.id()).paid().isZero()).isTrue();
	}

	@Test
	void aPaymentIsForTheInvoicesOfOnePayer() {
		InvoiceView mine = issued(this.order, "500.00");
		InvoiceView theirs = issued(this.fixtures.oneTimeOrder(LocalDate.of(2028, 12, 21), OTHER_PAYER), "500.00");
		assertRefused(new PaymentToAllocate(UuidV7.next(), Money.of("1000.00", "ETB"),
				List.of(new PaymentToAllocate.Share(mine.id(), Money.of("500.00", "ETB")),
						new PaymentToAllocate.Share(theirs.id(), Money.of("500.00", "ETB")))),
				BillingRefusedException.Reason.DIFFERENT_PAYERS);
		// All or nothing: the first share was not kept.
		assertThat(get(mine.id()).paid().isZero()).isTrue();
	}

	@Test
	void draftsAndPaidInvoicesTakeNoPaymentAndCustomersAllocateNone() {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("100.00", "ETB"))), STAFF, "admin-console"));
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), draft.id(), Money.of("100.00", "ETB")),
				BillingRefusedException.Reason.PAYMENT_NOT_ACCEPTED);

		InvoiceView invoice = issued(this.order, "100.00");
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("100.00", "ETB")), STAFF, "admin-console"));
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("1.00", "ETB")),
				BillingRefusedException.Reason.PAYMENT_NOT_ACCEPTED);

		InvoiceView another = issued(this.order, "100.00");
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), another.id(), Money.of("1.00", "ETB")), CUSTOMER, "customer-app")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED));
	}

	@Test
	void sharesMustAddUpToTheWholePayment() {
		InvoiceView invoice = issued(this.order, "500.00");
		assertThatThrownBy(() -> new PaymentToAllocate(UuidV7.next(), Money.of("600.00", "ETB"),
				List.of(new PaymentToAllocate.Share(invoice.id(), Money.of("500.00", "ETB")))))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anUnknownInvoiceIsNotFound() {
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), UuidV7.next(), Money.of("1.00", "ETB")), GATEWAY, "fake-gateway")))
			.isInstanceOf(InvoiceNotFoundException.class);
	}

	private void assertRefused(PaymentToAllocate payment, BillingRefusedException.Reason reason) {
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(reason));
	}

	private InvoiceView issued(AgreementView agreement, String amount) {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(agreement.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of(amount, "ETB"))), STAFF, "admin-console"));
		return inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "admin-console"));
	}

	private InvoiceView get(UUID invoiceId) {
		return inEthiopia(() -> this.invoices.get(invoiceId));
	}

}
