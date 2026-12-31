package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.promotions.PromotionsFixtures.code;
import static com.homeservice.api.promotions.PromotionsFixtures.etb;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.CheckoutDiscountSource;
import com.homeservice.api.billing.CheckoutDiscountSource.HeldDiscounts;
import com.homeservice.api.billing.CheckoutDiscountSource.HeldDiscountsChangedException;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceNotFoundException;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Promotion codes at checkout against the real database (Plan P1.Q1, promotions.yaml USAGE LIMITS,
 * ELIGIBILITY and HOLDS): the usage limit, also under concurrent applies, the eligibility rules,
 * the ways a hold is released and gives its use back, the commit's re-check, and the promotion's
 * maker-checker. Every amount and limit is illustrative (Design §5.2).
 */
@IntegrationTest
class PromotionCodeIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	static final Instant VALID_UNTIL = NOW.plus(Duration.ofDays(30));

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	CheckoutDiscountSource discountSource;

	@Autowired
	PromotionAdminService admin;

	@Autowired
	Timers timers;

	@Autowired
	List<TimerHandler> handlers;

	@Autowired
	PromotionsProperties properties;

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

	// --- Done when: a promotion code past its usage limit is refused ---

	@Test
	void aCodePastItsUsageLimitIsRefusedAndAReleasedHoldGivesItsUseBack() {
		String code = PromotionsFixtures.uniqueCode("LIMIT");
		PromotionView promotion = this.fixtures.active(code(code, 1, 1, VALID_UNTIL));
		UUID first = this.fixtures.newPayer();
		UUID second = this.fixtures.newPayer();
		InvoiceView firstInvoice = this.fixtures.visitInvoice(first, "1250.00");
		InvoiceView secondInvoice = this.fixtures.visitInvoice(second, "1250.00");

		CheckoutDiscountService.AppliedCode applied = this.fixtures.apply(firstInvoice, first, code.toLowerCase());
		assertThat(applied.created()).isTrue();
		assertThat(applied.panel().discounts()).singleElement().satisfies(discount -> {
			assertThat(discount.status()).isEqualTo(InvoiceDiscountStatus.HELD);
			assertThat(discount.amount()).isEqualTo(etb("125.00"));
		});
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);
		// The same code again on the same invoice: the same hold, no second use.
		assertThat(this.fixtures.apply(firstInvoice, first, code).created()).isFalse();
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);

		assertThat(this.fixtures.refusal(secondInvoice, second, code))
			.isEqualTo(PromotionInvalidInputException.USAGE_LIMIT_REACHED);
		assertThat(this.fixtures.discountStatuses(secondInvoice.id())).isEmpty();

		UUID held = applied.panel().discounts().getFirst().id();
		InvoiceDiscountsView removed = inEthiopia(
				() -> context.getBean(CheckoutDiscountService.class).remove(firstInvoice.id(), held, first));
		assertThat(removed.discounts()).isEmpty();
		assertThat(this.fixtures.usesCounted(promotion.id())).isZero();
		assertThat(this.fixtures.apply(secondInvoice, second, code).created()).isTrue();
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);
	}

	@Test
	void concurrentAppliesAtTheLimitGiveExactlyTheLimitInHolds() throws Exception {
		int limit = 3;
		int customers = 8;
		String code = PromotionsFixtures.uniqueCode("RACE");
		PromotionView promotion = this.fixtures.active(code(code, limit, 1, VALID_UNTIL));
		List<UUID> payers = new ArrayList<>();
		List<InvoiceView> invoices = new ArrayList<>();
		for (int i = 0; i < customers; i++) {
			UUID payer = this.fixtures.newPayer();
			payers.add(payer);
			invoices.add(this.fixtures.visitInvoice(payer, "1250.00"));
		}

		ExecutorService pool = Executors.newFixedThreadPool(customers);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<String>> outcomes = new ArrayList<>();
		try {
			for (int i = 0; i < customers; i++) {
				InvoiceView invoice = invoices.get(i);
				UUID payer = payers.get(i);
				outcomes.add(pool.submit(() -> {
					start.await();
					try {
						this.fixtures.apply(invoice, payer, code);
						return "held";
					}
					catch (PromotionInvalidInputException refused) {
						return refused.errors().getFirst().code();
					}
				}));
			}
			start.countDown();
			List<String> results = new ArrayList<>();
			for (Future<String> outcome : outcomes) {
				results.add(outcome.get(60, TimeUnit.SECONDS));
			}

			assertThat(results).filteredOn("held"::equals).hasSize(limit);
			assertThat(results).filteredOn(PromotionInvalidInputException.USAGE_LIMIT_REACHED::equals)
				.hasSize(customers - limit);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(limit);
		assertThat(this.fixtures.count("select count(*) from invoice_discounts where promotion_id = :id",
				Map.of("id", promotion.id())))
			.isEqualTo(limit);
	}

	@Test
	void aPerCustomerLimitIsCountedAcrossTheCustomersInvoices() {
		String code = PromotionsFixtures.uniqueCode("ONCE");
		this.fixtures.active(code(code, 10, 1, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView one = this.fixtures.visitInvoice(payer, "1250.00");
		InvoiceView two = this.fixtures.visitInvoice(payer, "1250.00");

		this.fixtures.apply(one, payer, code);

		assertThat(this.fixtures.refusal(two, payer, code)).isEqualTo(PromotionInvalidInputException.CUSTOMER_LIMIT_REACHED);
	}

	// --- Eligibility ---

	@Test
	void aFirstBookingCodeIsRefusedToAPayerWithAPaidBooking() {
		String code = PromotionsFixtures.uniqueCode("FIRST");
		this.fixtures.active(code(code, 10, 1, true, List.of(), VALID_UNTIL));
		UUID newcomer = this.fixtures.newPayer();
		UUID returning = this.fixtures.newPayer();
		this.fixtures.pay(this.fixtures.visitInvoice(returning, "1250.00"));
		InvoiceView returningInvoice = this.fixtures.visitInvoice(returning, "1250.00");

		assertThat(this.fixtures.refusal(returningInvoice, returning, code))
			.isEqualTo(PromotionInvalidInputException.FIRST_BOOKING_ONLY);
		assertThat(this.fixtures.apply(this.fixtures.visitInvoice(newcomer, "1250.00"), newcomer, code).created())
			.isTrue();
	}

	@Test
	void aCodeForOtherServicesAnInvoiceWithoutEligibleItemsAndABusinessInvoiceAreRefused() {
		String services = PromotionsFixtures.uniqueCode("SVC");
		this.fixtures.active(code(services, 10, 5, false, List.of("house-cleaning"), VALID_UNTIL));
		String any = PromotionsFixtures.uniqueCode("ANY");
		this.fixtures.active(code(any, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();

		// The order has no agreed service of the code's list.
		assertThat(this.fixtures.refusal(this.fixtures.visitInvoice(payer, "1250.00"), payer, services))
			.isEqualTo(PromotionInvalidInputException.SERVICE_NOT_ELIGIBLE);
		InvoiceView fee = this.fixtures.issuedInvoice(this.fixtures.order(payer), InvoiceItem.LATE_CANCELLATION_FEE,
				"300.00");
		assertThat(this.fixtures.refusal(fee, payer, any)).isEqualTo(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		InvoiceView business = this.fixtures.issuedInvoice(this.fixtures.businessOrder(payer), InvoiceItem.VISIT,
				"1250.00");
		assertThat(this.fixtures.refusal(business, payer, any)).isEqualTo(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		assertThat(this.fixtures.refusal(this.fixtures.visitInvoice(payer, "1250.00"), payer, "NO-SUCH-CODE"))
			.isEqualTo(PromotionInvalidInputException.CODE_NOT_FOUND);
	}

	@Test
	void aPausedCodeIsNotFoundAndItsHoldIsNoLongerCounted() {
		String code = PromotionsFixtures.uniqueCode("PAUSE");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.apply(invoice, payer, code);
		assertThat(heldOf(invoice).discountIds()).hasSize(1);

		inEthiopia(() -> this.admin.pause(promotion.id(), this.admin.get(promotion.id()).version(), null,
				PromotionsFixtures.CHECKER));

		assertThat(heldOf(invoice).discountIds()).isEmpty();
		assertThat(this.fixtures.panel(invoice, payer).discounts()).isEmpty();
		assertThat(this.fixtures.refusal(this.fixtures.visitInvoice(payer, "1250.00"), payer, code))
			.isEqualTo(PromotionInvalidInputException.CODE_NOT_FOUND);
	}

	// --- Releases ---

	@Test
	void aLapsedHoldIsReleasedByItsTimerAndGivesItsUseBack() {
		String code = PromotionsFixtures.uniqueCode("LAPSE");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID discountId = this.fixtures.apply(invoice, payer, code).panel().discounts().getFirst().id();
		Timer timer = inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(DiscountHoldExpiry.TARGET_TYPE, discountId))).getFirst();
		TimerHandler handler = handler(DiscountHoldExpiry.ACTION);

		// Before the hold time the handler retries; after it, the hold is released.
		assertThatThrownBy(() -> this.fixtures.inTransaction(() -> {
			handler.handle(timer);
			return null;
		})).isInstanceOf(IllegalStateException.class);
		this.clock.fixAt(timer.dueAt());
		this.fixtures.inTransaction(() -> {
			handler.handle(timer);
			return null;
		});

		assertThat(this.fixtures.statusOf("invoice_discounts", discountId)).isEqualTo("RELEASED");
		assertThat(this.fixtures.usesCounted(promotion.id())).isZero();
		assertThat(this.fixtures.count("select count(*) from invoice_discounts where id = :id and release_reason = 'HOLD_EXPIRED'",
				Map.of("id", discountId)))
			.isEqualTo(1);
	}

	@Test
	void anInvoiceThatClosesReleasesItsHolds() {
		String code = PromotionsFixtures.uniqueCode("CLOSE");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID discountId = this.fixtures.apply(invoice, payer, code).panel().discounts().getFirst().id();

		// Paid another way (a payment link, say): the invoice is PAID and takes no discount.
		this.fixtures.pay(invoice);

		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.fixtures.statusOf("invoice_discounts", discountId).equals("RELEASED"));
		assertThat(this.fixtures.usesCounted(promotion.id())).isZero();
		assertThat(this.fixtures.count(
				"select count(*) from invoice_discounts where id = :id and release_reason = 'INVOICE_CLOSED'",
				Map.of("id", discountId)))
			.isEqualTo(1);
	}

	// --- The commit's re-check ---

	@Test
	void aCommitAgainstHoldsThatChangedSinceTheyWereCountedWritesNothing() {
		String code = PromotionsFixtures.uniqueCode("STALE");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.apply(invoice, payer, code);
		InvoiceView current = this.fixtures.invoiceNow(invoice.id());
		HeldDiscounts counted = heldOf(current);
		assertThat(counted.total()).isEqualTo(etb("125.00"));

		// The promotion is paused after billing counted its hold: the commit refuses, and nothing is
		// written (no credit note, the hold still HELD).
		inEthiopia(() -> this.admin.pause(promotion.id(), this.admin.get(promotion.id()).version(), null,
				PromotionsFixtures.CHECKER));
		List<String> issued = new ArrayList<>();
		assertThatThrownBy(() -> this.fixtures.inTransaction(
				() -> this.discountSource.commitHeld(current, counted, (reason, amount) -> {
					issued.add(reason.name());
					throw new AssertionError("No credit note may be issued");
				})))
			.isInstanceOf(HeldDiscountsChangedException.class);
		assertThat(issued).isEmpty();
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("HELD");
		assertThat(this.fixtures.invoiceNow(invoice.id()).credited()).isEqualTo(etb("0.00"));

		// Counted with a different total: refused as well.
		HeldDiscounts wrongTotal = new HeldDiscounts(counted.discountIds(), etb("100.00"));
		inEthiopia(() -> this.admin.resume(promotion.id(), this.admin.get(promotion.id()).version(), null,
				PromotionsFixtures.CHECKER));
		assertThatThrownBy(() -> this.fixtures.inTransaction(
				() -> this.discountSource.commitHeld(current, wrongTotal, (reason, amount) -> {
					throw new AssertionError("No credit note may be issued");
				})))
			.isInstanceOf(HeldDiscountsChangedException.class);
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("HELD");
	}

	// --- Whose invoice, which discount, how many codes, how long a hold ---

	@Test
	void anotherCustomersInvoiceIsNotFoundToThePanelToApplyAndToRemove() {
		String code = PromotionsFixtures.uniqueCode("OWNER");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID owner = this.fixtures.newPayer();
		UUID stranger = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(owner, "1250.00");
		UUID held = this.fixtures.apply(invoice, owner, code).panel().discounts().getFirst().id();

		assertThatThrownBy(() -> this.fixtures.panel(invoice, stranger)).isInstanceOf(InvoiceNotFoundException.class);
		assertThatThrownBy(() -> this.fixtures.apply(invoice, stranger, code))
			.isInstanceOf(InvoiceNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> checkoutDiscounts().remove(invoice.id(), held, stranger)))
			.isInstanceOf(InvoiceNotFoundException.class);
		assertThat(this.fixtures.discountStatuses(invoice.id())).containsExactly("HELD");
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);
	}

	@Test
	void aDiscountOfAnotherInvoiceIsNotFoundThroughTheCustomersOwnInvoice() {
		String code = PromotionsFixtures.uniqueCode("WHICH");
		PromotionView promotion = this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID customer = this.fixtures.newPayer();
		UUID other = this.fixtures.newPayer();
		InvoiceView own = this.fixtures.visitInvoice(customer, "1250.00");
		InvoiceView theirs = this.fixtures.visitInvoice(other, "1250.00");
		UUID theirDiscount = this.fixtures.apply(theirs, other, code).panel().discounts().getFirst().id();

		assertThatThrownBy(() -> inEthiopia(() -> checkoutDiscounts().remove(own.id(), theirDiscount, customer)))
			.isInstanceOf(InvoiceDiscountNotFoundException.class);
		assertThat(this.fixtures.discountStatuses(theirs.id())).containsExactly("HELD");
		assertThat(this.fixtures.usesCounted(promotion.id())).isEqualTo(1);
	}

	@Test
	void codesPastTheHourlyLimitAreThrottledUntilTheHourEnds() {
		int limit = this.properties.market("ET").orElseThrow().codeAttemptsPerHour();
		String code = PromotionsFixtures.uniqueCode("GUESS");
		this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		for (int i = 0; i < limit; i++) {
			assertThat(this.fixtures.refusal(invoice, payer, "NOSUCHCODE" + i))
				.isEqualTo(PromotionInvalidInputException.CODE_NOT_FOUND);
		}

		// Right or wrong, the next code this hour is refused, with the seconds left in the hour.
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(20)));
		assertThatThrownBy(() -> this.fixtures.apply(invoice, payer, code))
			.isInstanceOfSatisfying(PromotionCodeAttemptsThrottledException.class,
					throttled -> assertThat(throttled.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2400"));
		assertThat(this.fixtures.discountStatuses(invoice.id())).isEmpty();

		this.clock.fixAt(NOW.plus(Duration.ofHours(1)));
		assertThat(this.fixtures.apply(invoice, payer, code).created()).isTrue();
	}

	@Test
	void aHoldPastItsTimeIsNotCountedEvenBeforeItsTimerReleasesIt() {
		String code = PromotionsFixtures.uniqueCode("UNTIL");
		this.fixtures.active(code(code, 10, 5, VALID_UNTIL));
		UUID payer = this.fixtures.newPayer();
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID discountId = this.fixtures.apply(invoice, payer, code).panel().discounts().getFirst().id();
		// The timer is cancelled, so only the hold's own time decides.
		assertThat(this.fixtures.inTransaction(() -> this.timers
			.cancel(TimerTarget.of(DiscountHoldExpiry.TARGET_TYPE, discountId), DiscountHoldExpiry.ACTION))).isEqualTo(1);
		Instant heldUntil = this.fixtures.inTransaction(() -> this.context.getBean(InvoiceDiscountRepository.class)
			.findById(discountId)
			.orElseThrow()
			.getHeldUntil());

		this.clock.fixAt(heldUntil.minusMillis(1));
		assertThat(heldOf(invoice).discountIds()).containsExactly(discountId);

		this.clock.fixAt(heldUntil);
		assertThat(heldOf(invoice).discountIds()).isEmpty();
		InvoiceDiscountsView panel = this.fixtures.panel(invoice, payer);
		assertThat(panel.discounts()).isEmpty();
		assertThat(panel.amountToPay()).isEqualTo(etb("1250.00"));
		assertThat(this.fixtures.statusOf("invoice_discounts", discountId)).isEqualTo("HELD");
	}

	// --- Maker-checker and lock versions ---

	@Test
	void aMakerCannotApproveTheirOwnPromotionAndAStaleLockVersionIsRefused() {
		PromotionView pending = this.fixtures.pending(code(PromotionsFixtures.uniqueCode("MAKER"), 10, 1, VALID_UNTIL));

		assertThatThrownBy(() -> inEthiopia(
				() -> this.admin.decide(pending.id(), pending.version(), true, null, PromotionsFixtures.MAKER)))
			.isInstanceOf(PromotionMakerCannotApproveException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.admin.decide(pending.id(), pending.version() - 1, true, null, PromotionsFixtures.CHECKER)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.admin.decide(pending.id(), pending.version(), false, null,
				PromotionsFixtures.CHECKER)))
			.isInstanceOf(PromotionInvalidInputException.class);

		PromotionView approved = inEthiopia(
				() -> this.admin.decide(pending.id(), pending.version(), true, null, PromotionsFixtures.CHECKER));
		assertThat(approved.status()).isEqualTo(PromotionStatus.ACTIVE);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.admin.submit(approved.id(), approved.version(), null, PromotionsFixtures.MAKER)))
			.isInstanceOf(PromotionStateConflictException.class);
	}

	@Test
	void anActiveCodeIsUniqueInTheMarket() {
		String code = PromotionsFixtures.uniqueCode("TAKEN");
		this.fixtures.draft(code(code, 10, 1, VALID_UNTIL));

		assertThatThrownBy(() -> this.fixtures.draft(code(code.toLowerCase(), 10, 1, VALID_UNTIL)))
			.isInstanceOfSatisfying(PromotionInvalidInputException.class, refused -> assertThat(refused.errors())
				.extracting(PromotionInvalidInputException.InputError::code)
				.contains(PromotionInvalidInputException.CODE_TAKEN));
	}

	private CheckoutDiscountService checkoutDiscounts() {
		return this.context.getBean(CheckoutDiscountService.class);
	}

	private HeldDiscounts heldOf(InvoiceView invoice) {
		InvoiceView current = this.fixtures.invoiceNow(invoice.id());
		return inEthiopia(() -> this.discountSource.heldDiscounts(current));
	}

	private TimerHandler handler(String action) {
		return this.handlers.stream().filter(handler -> handler.action().equals(action)).findFirst().orElseThrow();
	}

}
