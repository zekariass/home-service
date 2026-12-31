package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.inEthiopia;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.billing.BillingFixtures;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.NewInvoiceLine;
import com.homeservice.api.billing.PaymentToAllocate;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Promotion codes, service credit and invoices for the promotions tests, in Ethiopia, with obviously fake names and
 * illustrative amounts (Design §5.2). A code is approved by a second staff member (MAKER-CHECKER).
 * Every payer is new, so no other test's payments make a booking "not the first".
 * {@link #deleteCreated()} removes the promotions rows the test made, their timers and the
 * agreements; invoices, credit notes, status history and audit entries stay (append-only or not
 * deletable).
 */
public final class PromotionsFixtures {

	/** The maker: creates and submits. */
	public static final UUID MAKER_ID = UUID.fromString("01a2a257-0000-7000-8000-00000000a0e1");

	/** The checker: approves. */
	public static final UUID CHECKER_ID = UUID.fromString("01a2a257-0000-7000-8000-00000000a0e2");

	public static final Actor MAKER = Actor.staff(MAKER_ID.toString());

	public static final Actor CHECKER = Actor.staff(CHECKER_ID.toString());

	public static final String CURRENCY = "ETB";

	private static final Actor BILLING_STAFF = Actor.staff("staff-test-promotions");

	private static final AtomicInteger NUMBERS = new AtomicInteger();

	private final PromotionAdminService admin;

	private final CheckoutDiscountService checkout;

	private final ServiceCreditAdminService credits;

	private final ServiceCredits serviceCredits;

	private final InvoiceService invoices;

	private final AgreementService agreements;

	private final JdbcClient jdbc;

	private final TransactionTemplate transactions;

	private final BillingFixtures billing;

	private final List<UUID> promotionIds = new ArrayList<>();

	private final List<UUID> invoiceIds = new ArrayList<>();

	private final List<UUID> customerIds = new ArrayList<>();

	private final List<UUID> agreementIds = new ArrayList<>();

	private final List<UUID> businessAgreementIds = new ArrayList<>();

	public PromotionsFixtures(ApplicationContext context) {
		this.admin = context.getBean(PromotionAdminService.class);
		this.checkout = context.getBean(CheckoutDiscountService.class);
		this.credits = context.getBean(ServiceCreditAdminService.class);
		this.serviceCredits = context.getBean(ServiceCredits.class);
		this.invoices = context.getBean(InvoiceService.class);
		this.agreements = context.getBean(AgreementService.class);
		this.jdbc = context.getBean(JdbcClient.class);
		this.transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
	}

	/** A code unique to this run, upper case as stored. */
	public static String uniqueCode(String prefix) {
		return (prefix + NUMBERS.incrementAndGet() + UuidV7.next().toString().substring(30)).toUpperCase(java.util.Locale.ROOT);
	}

	public static Money etb(String amount) {
		return Money.of(amount, CURRENCY);
	}

	/** The terms of a 10 % code on visits (illustrative), with the limits given. */
	public static PromotionTerms code(String code, int usageLimit, int usageLimitPerCustomer, Instant validUntil) {
		return code(code, usageLimit, usageLimitPerCustomer, false, List.of(), validUntil);
	}

	public static PromotionTerms code(String code, int usageLimit, int usageLimitPerCustomer, boolean firstBookingOnly,
			List<String> serviceCodes, Instant validUntil) {
		return new PromotionTerms(List.of(new PromotionName("en", "Test discount " + code)), code,
				new PromotionTerms.Discount(DiscountType.PERCENTAGE, new BigDecimal("10"), null, null),
				new PromotionTerms.Eligibility(firstBookingOnly, serviceCodes, null,
						List.of(DiscountableItem.VISIT, DiscountableItem.OVERTIME)),
				usageLimit, usageLimitPerCustomer, null, null, validUntil);
	}

	/** A DRAFT promotion with the terms, made by {@link #MAKER}. */
	public PromotionView draft(PromotionTerms terms) {
		PromotionView created = inEthiopia(() -> this.admin.create(PromotionKind.CODE, terms, MAKER,
				"test-" + UuidV7.next(), "POST /api/v1/admin/promotions\n" + terms.code()));
		this.promotionIds.add(created.id());
		return created;
	}

	/** Submitted by the maker. */
	public PromotionView pending(PromotionTerms terms) {
		PromotionView draft = draft(terms);
		return inEthiopia(() -> this.admin.submit(draft.id(), draft.version(), null, MAKER));
	}

	/** Submitted by the maker and approved by the checker. */
	public PromotionView active(PromotionTerms terms) {
		PromotionView pending = pending(terms);
		return inEthiopia(() -> this.admin.decide(pending.id(), pending.version(), true, null, CHECKER));
	}

	/** A new payer, tracked for the clean-up. */
	public UUID newPayer() {
		UUID payer = UuidV7.next();
		this.customerIds.add(payer);
		return payer;
	}

	/** A one-time order of the payer, at the billing fixtures' illustrative visit price. */
	public AgreementView order(UUID payer) {
		AgreementView order = this.billing.oneTimeOrder(LocalDate.of(2029, 5, 12), payer);
		this.agreementIds.add(order.id());
		return order;
	}

	/** A one-time order of the payer under a business account (PR #101). */
	public AgreementView businessOrder(UUID payer) {
		NewAgreement agreement = new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, payer, UuidV7.next(),
				UuidV7.next(), "test-promotions-" + UuidV7.next(), BillingFixtures.ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2029, 5, 12), java.time.LocalTime.of(9, 0), Duration.ofHours(4)),
				BillingFixtures.VISIT_PRICE, null);
		AgreementView created = inEthiopia(
				() -> this.agreements.createFromAcceptedOffer(agreement, Actor.customer(payer.toString()), "customer-app"));
		this.businessAgreementIds.add(created.id());
		return created;
	}

	/** An ISSUED invoice of the order with one line of the item. */
	public InvoiceView issuedInvoice(AgreementView order, InvoiceItem item, String amount) {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(order.id(),
				List.of(NewInvoiceLine.of(item, etb(amount))), BILLING_STAFF, "test"));
		InvoiceView issued = inEthiopia(() -> this.invoices.issue(draft.id(), BILLING_STAFF, "test"));
		this.invoiceIds.add(issued.id());
		return issued;
	}

	/** An ISSUED invoice of a new order of the payer with one VISIT line. */
	public InvoiceView visitInvoice(UUID payer, String amount) {
		return issuedInvoice(order(payer), InvoiceItem.VISIT, amount);
	}

	/** Pays the invoice in full, as a confirmed gateway payment would: the payer has a paid booking. */
	public void pay(InvoiceView invoice) {
		inEthiopia(() -> this.invoices.allocatePayment(new PaymentToAllocate(UuidV7.next(), invoice.balance(),
				List.of(new PaymentToAllocate.Share(invoice.id(), invoice.balance()))), Actor.system("test-gateway"),
				"test"));
	}

	public CheckoutDiscountService.AppliedCode apply(InvoiceView invoice, UUID payer, String code) {
		return inEthiopia(() -> this.checkout.applyCode(invoice.id(), payer, code));
	}

	/** The refusal code of applying the code, or fails if it was applied. */
	public String refusal(InvoiceView invoice, UUID payer, String code) {
		try {
			apply(invoice, payer, code);
		}
		catch (PromotionInvalidInputException refused) {
			return refused.errors().getFirst().code();
		}
		throw new AssertionError("Expected the code to be refused");
	}

	// --- Service credit ---

	/** A GOODWILL grant by {@link #MAKER}: ACTIVE at or below the market's approval threshold. */
	public ServiceCreditGrantView goodwill(UUID customerId, String amount) {
		trackCustomer(customerId);
		return inEthiopia(() -> this.credits.grantGoodwill(customerId, etb(amount), GoodwillReason.SERVICE_ISSUE, null,
				MAKER, "test-" + UuidV7.next(), "POST goodwill " + UuidV7.next()));
	}

	/** A GUARANTEE grant through the published API, ACTIVE at once. */
	public ServiceCreditGrantView guarantee(UUID customerId, String amount) {
		trackCustomer(customerId);
		return inEthiopia(() -> this.serviceCredits.grant(customerId, etb(amount), ServiceCreditSource.GUARANTEE,
				UuidV7.next(), "test-" + UuidV7.next()));
	}

	public CheckoutDiscountService.AppliedCode applyCredit(InvoiceView invoice, UUID payer, @Nullable String maximum) {
		return inEthiopia(() -> this.checkout.applyCredit(invoice.id(), payer, (maximum == null) ? null : etb(maximum)));
	}

	/** The refusal code of using credit, or fails if it was held. */
	public String creditRefusal(InvoiceView invoice, UUID payer, @Nullable String maximum) {
		try {
			applyCredit(invoice, payer, maximum);
		}
		catch (PromotionInvalidInputException refused) {
			return refused.errors().getFirst().code();
		}
		throw new AssertionError("Expected the credit to be refused");
	}

	/** A grant's stored amounts: what remains and what is held, and its status. */
	public record GrantRow(String status, BigDecimal remaining, BigDecimal held) {

		public GrantRow(String status, String remaining, String held) {
			this(status, new BigDecimal(remaining), new BigDecimal(held));
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof GrantRow row && this.status.equals(row.status)
					&& this.remaining.compareTo(row.remaining) == 0 && this.held.compareTo(row.held) == 0;
		}

		@Override
		public int hashCode() {
			return this.status.hashCode();
		}

	}

	public GrantRow grantRow(UUID grantId) {
		return this.jdbc.sql("select status, remaining_amount, held_amount from service_credit_grants where id = :id")
			.param("id", grantId)
			.query((rs, row) -> new GrantRow(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3)))
			.single();
	}

	/** The amounts the discount reserves, by grant, at ETB's two decimals. */
	public Map<UUID, BigDecimal> reservations(UUID discountId) {
		Map<UUID, BigDecimal> shares = new java.util.LinkedHashMap<>();
		this.jdbc.sql("select grant_id, amount from invoice_discount_grants where discount_id = :id order by grant_id")
			.param("id", discountId)
			.query((rs, row) -> shares.put(rs.getObject(1, UUID.class), rs.getBigDecimal(2).setScale(2)))
			.list();
		return shares;
	}

	public InvoiceDiscountsView panel(InvoiceView invoice, UUID payer) {
		return inEthiopia(() -> this.checkout.panel(invoice.id(), payer));
	}

	public InvoiceView invoiceNow(UUID invoiceId) {
		return inEthiopia(() -> this.invoices.get(invoiceId));
	}

	public <T> T inTransaction(Supplier<T> work) {
		return inEthiopia(() -> this.transactions.execute(status -> work.get()));
	}

	public String statusOf(String table, UUID id) {
		return this.jdbc.sql("select status from " + table + " where id = :id")
			.param("id", id)
			.query(String.class)
			.single();
	}

	/** The code's counted uses (HELD plus APPLIED). */
	public int usesCounted(UUID promotionId) {
		return this.jdbc.sql("select uses_counted from promotions where id = :id")
			.param("id", promotionId)
			.query(Integer.class)
			.single();
	}

	public List<String> discountStatuses(UUID invoiceId) {
		return this.jdbc.sql("select status from invoice_discounts where invoice_id = :invoice order by id")
			.param("invoice", invoiceId)
			.query(String.class)
			.list();
	}

	public long count(String sql, Map<String, Object> params) {
		return this.jdbc.sql(sql).params(params).query(Long.class).single();
	}

	/** Tracks a promotion made another way, for the clean-up. */
	public void track(UUID promotionId) {
		this.promotionIds.add(promotionId);
	}

	/** Tracks a customer whose attempts and accounts the clean-up deletes. */
	public void trackCustomer(UUID customerId) {
		this.customerIds.add(customerId);
	}

	public @Nullable UUID lastInvoice() {
		return this.invoiceIds.isEmpty() ? null : this.invoiceIds.getLast();
	}

	public void deleteCreated() {
		try {
			this.billing.deleteCreated();
		}
		finally {
			deleteRows();
		}
	}

	private void deleteRows() {
		for (UUID invoiceId : this.invoiceIds) {
			deleteDiscountsWhere("invoice_id = :id", invoiceId);
		}
		for (UUID promotionId : this.promotionIds) {
			deleteDiscountsWhere("promotion_id = :id", promotionId);
			this.jdbc.sql("delete from shared_timer where target_id = :id").param("id", promotionId).update();
			this.jdbc.sql("delete from promotion_customer_uses where promotion_id = :id").param("id", promotionId).update();
			this.jdbc.sql("delete from promotions where id = :id").param("id", promotionId).update();
		}
		for (UUID customerId : this.customerIds) {
			String grants = "select id from service_credit_grants where customer_id = :id";
			this.jdbc.sql("delete from shared_timer where target_id in (" + grants + ")").param("id", customerId).update();
			this.jdbc.sql("delete from invoice_discount_grants where grant_id in (" + grants + ")").param("id", customerId)
				.update();
			this.jdbc.sql("delete from service_credit_grants where customer_id = :id").param("id", customerId).update();
			this.jdbc.sql("delete from promotion_code_attempts where customer_id = :id").param("id", customerId).update();
			this.jdbc.sql("delete from service_credit_accounts where customer_id = :id").param("id", customerId).update();
		}
		this.jdbc.sql("""
				delete from notification_deliveries where notification_id in (
				    select id from notifications where notification_type = :type)""")
			.param("type", ServiceCreditExpiryNotices.TYPE)
			.update();
		this.jdbc.sql("delete from notifications where notification_type = :type")
			.param("type", ServiceCreditExpiryNotices.TYPE)
			.update();
		this.jdbc.sql("delete from promotion_idempotency_keys where caller in (:callers)")
			.param("callers", List.of("staff:" + MAKER_ID, "staff:" + CHECKER_ID))
			.update();
		this.jdbc.sql("delete from shared_timer where target_type = :type")
			.param("type", PromotionIdempotency.PURGE_TARGET_TYPE)
			.update();
		for (UUID agreementId : this.businessAgreementIds) {
			// As BillingFixtures does for its own agreements.
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("""
					DELETE FROM shared_timer WHERE target_id = :agreement
					   OR target_id IN (SELECT id FROM invoices WHERE agreement_id = :agreement)
					""").params(ids).update();
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		this.businessAgreementIds.clear();
		this.promotionIds.clear();
		this.invoiceIds.clear();
		this.customerIds.clear();
		this.agreementIds.clear();
	}

	private void deleteDiscountsWhere(String condition, UUID id) {
		String discounts = "select id from invoice_discounts where " + condition;
		this.jdbc.sql("delete from shared_timer where target_id in (" + discounts + ")").param("id", id).update();
		this.jdbc.sql("delete from invoice_discount_grants where discount_id in (" + discounts + ")").param("id", id).update();
		this.jdbc.sql("delete from invoice_discount_lines where discount_id in (" + discounts + ")").param("id", id).update();
		this.jdbc.sql("delete from invoice_discounts where " + condition).param("id", id).update();
	}

}
