package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.promotions.PromotionsFixtures.code;
import static com.homeservice.api.promotions.PromotionsFixtures.etb;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.CheckoutDiscountSource;
import com.homeservice.api.billing.CheckoutDiscountSource.HeldDiscounts;
import com.homeservice.api.billing.CreditNoteReason;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Service credit at checkout against the real database (Plan P1.Q1b, promotions.yaml
 * applyMyServiceCredit, STACKING AND AMOUNTS, USAGE LIMITS): the amount, spent soonest expiry first,
 * after the code and recalculated when a code is held, never spent twice, released and committed
 * with the grants it reserves. Every amount is illustrative (Design §5.2); the market's goodwill
 * approval threshold is ETB 500.00 (application.yaml, illustrative).
 */
@IntegrationTest
@org.springframework.test.context.event.RecordApplicationEvents
class ServiceCreditCheckoutIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	static final Instant VALID_UNTIL = NOW.plus(Duration.ofDays(30));

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	CheckoutDiscountSource discountSource;

	@Autowired
	ServiceCreditAdminService admin;

	@Autowired
	InvoiceService invoices;

	@Autowired
	Timers timers;

	@Autowired
	List<TimerHandler> handlers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	org.springframework.test.context.event.ApplicationEvents events;

	PromotionsFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new PromotionsFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- The amount, and which grants it is spent from ---

	@Test
	void creditIsHeldFromTheSoonestExpiringGrantFirstUpToTheAmountAsked() {
		UUID payer = this.fixtures.newPayer();
		// The older grant waits for approval, so it expires after the newer one.
		ServiceCreditGrantView later = this.fixtures.goodwill(payer, "600.00");
		this.clock.fixAt(NOW.plus(Duration.ofHours(1)));
		ServiceCreditGrantView sooner = this.fixtures.goodwill(payer, "100.00");
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));
		inEthiopia(() -> this.admin.decide(later.id(), later.version(), true, null, PromotionsFixtures.CHECKER));
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");

		CheckoutDiscountService.AppliedCode applied = this.fixtures.applyCredit(invoice, payer, "150.00");

		assertThat(applied.created()).isTrue();
		InvoiceDiscountView credit = applied.panel().discounts().getFirst();
		assertThat(credit.kind()).isEqualTo(InvoiceDiscountKind.SERVICE_CREDIT);
		assertThat(credit.status()).isEqualTo(InvoiceDiscountStatus.HELD);
		assertThat(credit.amount()).isEqualTo(etb("150.00"));
		assertThat(credit.cappedBy()).isEqualTo(DiscountCap.REQUESTED_AMOUNT);
		assertThat(credit.grantIds()).containsExactlyInAnyOrder(later.id(), sooner.id());
		assertThat(this.fixtures.reservations(credit.id()))
			.containsExactly(sorted(Map.entry(sooner.id(), new BigDecimal("100.00")), Map.entry(later.id(), new BigDecimal("50.00"))));
		assertThat(this.fixtures.grantRow(sooner.id()))
			.isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "100.00", "100.00"));
		assertThat(this.fixtures.grantRow(later.id()))
			.isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "600.00", "50.00"));
		assertThat(applied.panel().held()).isEqualTo(etb("150.00"));
		assertThat(applied.panel().amountToPay()).isEqualTo(etb("1100.00"));
		assertThat(applied.panel().creditAvailable()).isEqualTo(etb("550.00"));
		assertThat(applied.panel().canUseCredit()).isTrue();
	}

	@Test
	void sendingItAgainReplacesTheHoldWithTheNewCalculation() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "300.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID first = this.fixtures.applyCredit(invoice, payer, "100.00").panel().discounts().getFirst().id();

		CheckoutDiscountService.AppliedCode again = this.fixtures.applyCredit(invoice, payer, null);

		assertThat(again.created()).isFalse();
		InvoiceDiscountView replaced = again.panel().discounts().getFirst();
		assertThat(replaced.id()).isNotEqualTo(first);
		assertThat(replaced.amount()).isEqualTo(etb("300.00"));
		assertThat(replaced.cappedBy()).isEqualTo(DiscountCap.AVAILABLE_CREDIT);
		assertThat(this.fixtures.statusOf("invoice_discounts", first)).isEqualTo("RELEASED");
		assertThat(releaseReason(first)).isEqualTo("REPLACED");
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "300.00", "300.00"));
		assertThat(again.panel().creditAvailable()).isNull();
	}

	// --- Credit after the code (Q3) ---

	@Test
	void heldCreditIsRecalculatedAfterACodeIsHeldSoTheCodeIsCalculatedBeforeIt() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "500.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		UUID first = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();
		assertThat(this.fixtures.panel(invoice, payer).amountToPay()).isEqualTo(etb("1.00"));
		String code = activeCode();

		InvoiceDiscountsView panel = this.fixtures.apply(invoice, payer, code).panel();

		// The code takes 10 % of the whole 300.00; the credit what is left above the floor.
		assertThat(panel.discounts()).extracting(InvoiceDiscountView::kind, InvoiceDiscountView::amount,
				InvoiceDiscountView::cappedBy)
			.containsExactly(org.assertj.core.groups.Tuple.tuple(InvoiceDiscountKind.PROMOTION_CODE, etb("30.00"), null),
					org.assertj.core.groups.Tuple.tuple(InvoiceDiscountKind.SERVICE_CREDIT, etb("269.00"),
							DiscountCap.MINIMUM_AMOUNT_TO_PAY));
		assertThat(panel.amountToPay()).isEqualTo(etb("1.00"));
		assertThat(releaseReason(first)).isEqualTo("REPLACED");
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "500.00", "269.00"));
		assertThat(heldOf(invoice).total()).isEqualTo(etb("299.00"));
	}

	@Test
	void creditUsedAfterACodeTakesWhatTheCodeLeaves() {
		UUID payer = this.fixtures.newPayer();
		this.fixtures.goodwill(payer, "500.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		this.fixtures.apply(invoice, payer, activeCode());

		InvoiceDiscountsView panel = this.fixtures.applyCredit(invoice, payer, null).panel();

		assertThat(panel.discounts()).extracting(InvoiceDiscountView::amount).containsExactly(etb("30.00"), etb("269.00"));
		assertThat(heldOf(invoice).discountIds()).hasSize(2);
	}

	// --- Refusals ---

	@Test
	void withoutCreditTheControlIsNotOfferedAndUsingItIsNoCreditAvailable() {
		UUID payer = this.fixtures.newPayer();
		this.fixtures.trackCustomer(payer);
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");

		InvoiceDiscountsView panel = this.fixtures.panel(invoice, payer);

		assertThat(panel.creditAvailable()).isNull();
		assertThat(panel.canUseCredit()).isFalse();
		assertThat(this.fixtures.creditRefusal(invoice, payer, null))
			.isEqualTo(PromotionInvalidInputException.NO_CREDIT_AVAILABLE);
	}

	@Test
	void aMaximumThatIsNotAPositiveAmountOfTheInvoicesCurrencyAtItsDecimalsIsInvalid() {
		UUID payer = this.fixtures.newPayer();
		this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");

		for (com.homeservice.api.shared.money.Money maximum : List.of(etb("0.00"), etb("10.005"),
				com.homeservice.api.shared.money.Money.of("10.00", "UGX"))) {
			assertThatThrownBy(() -> inEthiopia(() -> this.context.getBean(CheckoutDiscountService.class)
				.applyCredit(invoice.id(), payer, maximum)))
				.isInstanceOfSatisfying(PromotionInvalidInputException.class, refused -> assertThat(refused.errors())
					.containsExactly(new PromotionInvalidInputException.InputError("/maximumAmount", "invalid")));
		}
		assertThat(this.fixtures.discountStatuses(invoice.id())).isEmpty();
	}

	@Test
	void aBusinessAccountsInvoiceTakesNoCredit() {
		UUID payer = this.fixtures.newPayer();
		this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.issuedInvoice(this.fixtures.businessOrder(payer), InvoiceItem.VISIT,
				"1250.00");

		assertThat(this.fixtures.creditRefusal(invoice, payer, null))
			.isEqualTo(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		assertThat(this.fixtures.panel(invoice, payer).canUseCredit()).isFalse();
	}

	@Test
	void creditAlreadyAppliedOnTheInvoiceCannotBeReplaced() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(invoice, payer, "40.00");
		commit(invoice);

		assertThatThrownBy(() -> this.fixtures.applyCredit(invoice, payer, null))
			.isInstanceOf(PromotionStateConflictException.class);
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "60.00", "0.00"));
		assertThat(this.fixtures.panel(invoice, payer).canUseCredit()).isFalse();
	}

	// --- Never spent twice ---

	@Test
	void creditHeldOnOneInvoiceIsNotAvailableOnAnother() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView first = this.fixtures.visitInvoice(payer, "1250.00");
		InvoiceView second = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(first, payer, null);

		assertThat(this.fixtures.creditRefusal(second, payer, null))
			.isEqualTo(PromotionInvalidInputException.NO_CREDIT_AVAILABLE);
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "100.00", "100.00"));
	}

	@Test
	void aCreditHoldWaitsForTheCreditAccountAndThenSeesWhatAConcurrentCheckoutHeld() throws Exception {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView first = this.fixtures.visitInvoice(payer, "1250.00");
		InvoiceView second = this.fixtures.visitInvoice(payer, "1250.00");
		CreditAccountLock lock = new CreditAccountLock(this.jdbc, this.transactionManager);

		Object outcome = lock.whileWaiting(payer, () -> this.fixtures.applyCredit(second, payer, null),
				() -> this.context.getBean(CheckoutDiscountService.class).applyCredit(first.id(), payer, null));

		assertThat(outcome).isInstanceOfSatisfying(PromotionInvalidInputException.class,
				refused -> assertThat(refused.errors().getFirst().code())
					.isEqualTo(PromotionInvalidInputException.NO_CREDIT_AVAILABLE));
		assertThat(this.fixtures.discountStatuses(first.id())).containsExactly("HELD");
		assertThat(this.fixtures.discountStatuses(second.id())).isEmpty();
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "100.00", "100.00"));
	}

	// --- Release and commit ---

	@Test
	void removingTheCreditGivesItBackToTheGrants() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID credit = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();

		InvoiceDiscountsView panel = inEthiopia(
				() -> this.context.getBean(CheckoutDiscountService.class).remove(invoice.id(), credit, payer));

		assertThat(panel.discounts()).isEmpty();
		assertThat(panel.creditAvailable()).isEqualTo(etb("100.00"));
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "100.00", "0.00"));
	}

	@Test
	void aLapsedCreditHoldIsReleasedByItsTimerAndGivesTheCreditBack() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID credit = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();
		Timer timer = inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(DiscountHoldExpiry.TARGET_TYPE, credit)))
			.getFirst();

		this.clock.fixAt(timer.dueAt());
		this.fixtures.inTransaction(() -> {
			handler(DiscountHoldExpiry.ACTION).handle(timer);
			return null;
		});

		assertThat(releaseReason(credit)).isEqualTo("HOLD_EXPIRED");
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "100.00", "0.00"));
	}

	@Test
	void aCommitIssuesAServiceCreditNoteAndSpendsTheGrantsUsingUpAnEmptyOne() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView small = this.fixtures.guarantee(payer, "100.00");
		ServiceCreditGrantView large = this.fixtures.guarantee(payer, "400.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(invoice, payer, "250.00");

		commit(invoice);

		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).singleElement().satisfies(note -> {
			assertThat(note.reason()).isEqualTo(CreditNoteReason.SERVICE_CREDIT);
			assertThat(note.amount()).isEqualTo(etb("250.00"));
		});
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("APPLIED");
		assertThat(this.fixtures.grantRow(small.id())).isEqualTo(new PromotionsFixtures.GrantRow("EXHAUSTED", "0.00", "0.00"));
		assertThat(this.fixtures.grantRow(large.id())).isEqualTo(new PromotionsFixtures.GrantRow("ACTIVE", "250.00", "0.00"));
		assertThat(inEthiopia(() -> this.context.getBean(com.homeservice.api.administration.StatusHistory.class)
			.timeline(com.homeservice.api.billing.BillingFixtures.ETHIOPIA, ServiceCreditGrantLifecycle.RECORD_TYPE,
					small.id())))
			.extracting(entry -> entry.newStatus())
			.containsExactly("ACTIVE", "EXHAUSTED");
	}

	@Test
	void aHoldOnAGrantThatExpiredMeanwhileIsNotCountedAtTheAttempt() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(invoice, payer, null);
		assertThat(heldOf(invoice).total()).isEqualTo(etb("100.00"));

		// The grant's expiry passes before its expiry timer ran and before the hold lapses.
		this.jdbc.sql("update service_credit_grants set expires_at = :at where id = :id")
			.param("at", java.sql.Timestamp.from(NOW.plusSeconds(60)))
			.param("id", grant.id())
			.update();
		this.clock.fixAt(NOW.plusSeconds(61));

		assertThat(heldOf(invoice).discountIds()).isEmpty();
		assertThat(this.fixtures.panel(invoice, payer).discounts()).isEmpty();
	}

	// --- A voided invoice gives back what its discounts took (Q12) ---

	@Test
	void aVoidedInvoiceGivesBackItsCodeUseAndItsCreditWithTheOriginalExpiry() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		PromotionView promotion = this.fixtures.active(code(PromotionsFixtures.uniqueCode("VOID"), 10, 1, VALID_UNTIL));
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		this.fixtures.apply(invoice, payer, java.util.Objects.requireNonNull(promotion.code()));
		UUID credit = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getLast().id();
		commit(invoice);
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("EXHAUSTED", "0.00", "0.00"));
		// Cancelled a day later: the credit keeps the original grant's expiry, not a fresh one.
		Instant voidedAt = NOW.plus(Duration.ofDays(1));
		this.clock.fixAt(voidedAt);

		voidUnpaid(invoice);

		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.discountStatuses(invoice.id()).equals(List.of("RESTORED", "RESTORED")));
		assertThat(this.fixtures.usesCounted(promotion.id())).isZero();
		ServiceCreditsView credits = inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer));
		assertThat(credits.available()).isEqualTo(etb("100.00"));
		assertThat(credits.grants()).filteredOn(view -> view.source() == ServiceCreditSource.RESTORED)
			.singleElement()
			.satisfies(restored -> {
				assertThat(restored.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
				assertThat(restored.amount()).isEqualTo(etb("100.00"));
				assertThat(restored.sourceReference()).isEqualTo(credit);
				assertThat(restored.activatedAt()).isEqualTo(voidedAt);
				assertThat(restored.expiresAt()).isEqualTo(grant.expiresAt());
			});
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("EXHAUSTED", "0.00", "0.00"));
		assertThat(inEthiopia(() -> this.context.getBean(com.homeservice.api.administration.StatusHistory.class)
			.timeline(com.homeservice.api.billing.BillingFixtures.ETHIOPIA, InvoiceDiscountLifecycle.RECORD_TYPE, credit)))
			.extracting(entry -> entry.newStatus())
			.containsExactly("HELD", "APPLIED", "RESTORED");
	}

	@Test
	void creditWhoseGrantHasExpiredIsNotRestored() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		this.fixtures.applyCredit(invoice, payer, null);
		commit(invoice);
		this.jdbc.sql("update service_credit_grants set expires_at = :at where id = :id")
			.param("at", java.sql.Timestamp.from(NOW.plusSeconds(60)))
			.param("id", grant.id())
			.update();
		this.clock.fixAt(NOW.plusSeconds(60));

		voidUnpaid(invoice);

		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.discountStatuses(invoice.id()).equals(List.of("RESTORED")));
		assertThat(inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer)).grants())
			.extracting(ServiceCreditGrantView::id)
			.containsExactly(grant.id());
	}

	@Test
	void aVoidedInvoiceGivesBackEachGrantItsOwnShareWithItsOwnExpiry() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView first = this.fixtures.goodwill(payer, "100.00");
		this.clock.fixAt(NOW.plus(Duration.ofHours(1)));
		ServiceCreditGrantView second = this.fixtures.goodwill(payer, "150.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID credit = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();
		commit(invoice);
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("APPLIED");
		assertThat(first.expiresAt()).isNotEqualTo(second.expiresAt());
		this.clock.fixAt(NOW.plus(Duration.ofDays(1)));

		voidUnpaid(invoice);

		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.discountStatuses(invoice.id()).equals(List.of("RESTORED")));
		ServiceCreditsView credits = inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer));
		assertThat(credits.available()).isEqualTo(etb("250.00"));
		assertThat(credits.grants()).filteredOn(view -> view.source() == ServiceCreditSource.RESTORED)
			.allSatisfy(restored -> {
				assertThat(restored.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
				assertThat(restored.sourceReference()).isEqualTo(credit);
			})
			.extracting(ServiceCreditGrantView::amount, ServiceCreditGrantView::expiresAt)
			.containsExactlyInAnyOrder(org.assertj.core.api.Assertions.tuple(etb("100.00"), first.expiresAt()),
					org.assertj.core.api.Assertions.tuple(etb("150.00"), second.expiresAt()));
	}

	@Test
	void creditFromAGrantStaffRevokedIsNotRestored() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "400.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(invoice, payer, "100.00");
		commit(invoice);
		long version = inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer))
			.grants()
			.stream()
			.filter(view -> view.id().equals(grant.id()))
			.findFirst()
			.orElseThrow()
			.version();
		inEthiopia(() -> this.admin.revoke(grant.id(), version, RevocationReason.ABUSE, "Test note",
				PromotionsFixtures.CHECKER));

		voidUnpaid(invoice);

		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.discountStatuses(invoice.id()).equals(List.of("RESTORED")));
		ServiceCreditsView credits = inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer));
		assertThat(credits.grants()).extracting(ServiceCreditGrantView::id).containsExactly(grant.id());
		assertThat(credits.available()).isEqualTo(etb("0.00"));
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("REVOKED", "0.00", "0.00"));
	}

	@Test
	void aPaidInvoiceKeepsWhatItsDiscountsTook() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		this.fixtures.applyCredit(invoice, payer, null);
		commit(invoice);

		this.fixtures.pay(this.fixtures.invoiceNow(invoice.id()));

		awaitHandled(invoice, com.homeservice.api.billing.InvoiceStatus.PAID);
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("APPLIED");
		assertThat(inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer)).grants())
			.extracting(ServiceCreditGrantView::id)
			.containsExactly(grant.id());
	}

	@Test
	void aPartlyPaidInvoiceKeepsWhatItsDiscountsTook() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "300.00");
		this.fixtures.applyCredit(invoice, payer, null);
		commit(invoice);

		inEthiopia(() -> this.invoices.allocatePayment(new com.homeservice.api.billing.PaymentToAllocate(
				com.homeservice.api.shared.id.UuidV7.next(), etb("50.00"),
				List.of(new com.homeservice.api.billing.PaymentToAllocate.Share(invoice.id(), etb("50.00")))),
				Actor.system("test-gateway"), "test"));

		assertThat(this.fixtures.statusOf("invoices", invoice.id())).isEqualTo("PARTLY_PAID");
		awaitHandled(invoice, com.homeservice.api.billing.InvoiceStatus.PARTLY_PAID);
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("APPLIED");
		assertThat(inEthiopia(() -> this.context.getBean(ServiceCredits.class).forStaff(payer)).grants())
			.extracting(ServiceCreditGrantView::id)
			.containsExactly(grant.id());
	}

	// --- Helpers ---

	/** Waits until the releases listener has handled the invoice's change to this status. */
	private void awaitHandled(InvoiceView invoice, com.homeservice.api.billing.InvoiceStatus status) {
		com.homeservice.api.billing.InvoiceStatusChanged changed = this.events
			.stream(com.homeservice.api.billing.InvoiceStatusChanged.class)
			.filter(event -> event.invoiceId().equals(invoice.id()) && event.to() == status)
			.findFirst()
			.orElseThrow();
		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.count(
					"select count(*) from shared_processed_event where consumer = :consumer and event_id = :id",
					Map.of("consumer", InvoiceClosedReleases.CONSUMER, "id", changed.eventId())) == 1);
	}

	/** Credits what the invoice still owes before anything is paid: billing voids it (CANCEL_BY_CREDIT). */
	private void voidUnpaid(InvoiceView invoice) {
		InvoiceView current = inEthiopia(() -> this.invoices.get(invoice.id()));
		inEthiopia(() -> this.invoices.issueCreditNote(invoice.id(), CreditNoteReason.CORRECTION, current.balance(),
				Actor.system("test"), "test"));
		assertThat(this.fixtures.statusOf("invoices", invoice.id())).isEqualTo("VOID");
	}

	private String activeCode() {
		String code = PromotionsFixtures.uniqueCode("CREDIT");
		this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		return code;
	}

	private HeldDiscounts heldOf(InvoiceView invoice) {
		return inEthiopia(() -> this.discountSource.heldDiscounts(this.invoices.get(invoice.id())));
	}

	private void commit(InvoiceView invoice) {
		this.fixtures.inTransaction(() -> {
			InvoiceView current = this.invoices.get(invoice.id());
			return this.discountSource.commitHeld(current, this.discountSource.heldDiscounts(current),
					(reason, amount) -> this.invoices.issueCreditNote(invoice.id(), reason, amount, Actor.system("test"),
							"test"));
		});
	}

	private String releaseReason(UUID discountId) {
		return this.jdbc.sql("select release_reason from invoice_discounts where id = :id")
			.param("id", discountId)
			.query(String.class)
			.single();
	}

	private TimerHandler handler(String action) {
		return this.handlers.stream().filter(handler -> handler.action().equals(action)).findFirst().orElseThrow();
	}

	@SafeVarargs
	private static Map.Entry<UUID, BigDecimal>[] sorted(Map.Entry<UUID, BigDecimal>... entries) {
		java.util.Arrays.sort(entries, Map.Entry.comparingByKey());
		return entries;
	}

}
