package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.BillingFixtures.inUganda;
import static com.homeservice.api.promotions.PromotionsFixtures.CHECKER;
import static com.homeservice.api.promotions.PromotionsFixtures.CHECKER_ID;
import static com.homeservice.api.promotions.PromotionsFixtures.MAKER;
import static com.homeservice.api.promotions.PromotionsFixtures.MAKER_ID;
import static com.homeservice.api.promotions.PromotionsFixtures.etb;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.CheckoutDiscountSource;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Service credit grants against the real database (Plan P1.Q1b, promotions.yaml
 * createAdminServiceCreditGrant, decideAdminServiceCreditGrant, revokeAdminServiceCreditGrant,
 * getMyServiceCredits, CREDIT ACCOUNTS, Q17, Q18): goodwill credit ACTIVE at or below the approval
 * threshold and decided by a checker above it, revocation, expiry and its reminder, the published
 * grant API, and what the customer and staff see. The market's illustrative settings
 * (application.yaml, Design §5.2): approval threshold ETB 500.00, goodwill and guarantee credit 90
 * days, reminder 7 days before, finished grants listed 365 days.
 */
@IntegrationTest
@RecordApplicationEvents
class ServiceCreditGrantsIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	static final Duration EXPIRY = Duration.ofDays(90);

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ServiceCreditAdminService admin;

	@Autowired
	ServiceCredits credits;

	@Autowired
	CheckoutDiscountSource discountSource;

	@Autowired
	InvoiceService invoices;

	@Autowired
	StatusHistory history;

	@Autowired
	Timers timers;

	@Autowired
	List<TimerHandler> handlers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	ApplicationEvents events;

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

	// --- Goodwill and the approval threshold ---

	@Test
	void goodwillAtTheThresholdIsActiveAtOnceWithItsTimersItsEventItsHistoryAndItsAudit() {
		UUID payer = this.fixtures.newPayer();

		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "500.00");

		assertThat(grant.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
		assertThat(grant.source()).isEqualTo(ServiceCreditSource.GOODWILL);
		assertThat(grant.amount()).isEqualTo(etb("500.00"));
		assertThat(grant.remaining()).isEqualTo(etb("500.00"));
		assertThat(grant.grantedBy()).isEqualTo(MAKER_ID);
		assertThat(grant.activatedAt()).isEqualTo(NOW);
		assertThat(grant.expiresAt()).isEqualTo(NOW.plus(EXPIRY));
		assertThat(timersOf(grant.id())).containsExactlyInAnyOrderEntriesOf(Map.of(ServiceCreditGrants.EXPIRY_ACTION,
				NOW.plus(EXPIRY), ServiceCreditGrants.REMINDER_ACTION, NOW.plus(EXPIRY).minus(Duration.ofDays(7))));
		assertThat(this.events.stream(ServiceCreditGranted.class).filter(event -> event.grantId().equals(grant.id())))
			.singleElement()
			.satisfies(event -> {
				assertThat(event.marketId()).isEqualTo(ETHIOPIA);
				assertThat(event.customerId()).isEqualTo(payer);
				assertThat(event.source()).isEqualTo(ServiceCreditSource.GOODWILL);
			});
		assertThat(timeline(grant.id())).singleElement().satisfies(entry -> {
			assertThat(entry.newStatus()).isEqualTo("ACTIVE");
			assertThat(entry.event()).isEqualTo(ServiceCreditGrantLifecycle.GRANT_EVENT);
		});
		assertThat(audited(grant.id())).containsExactly("promotions.service-credit.granted");
		assertThat(auditDetails(grant.id())).contains("500.00", "SERVICE_ISSUE").doesNotContain("note");
		assertThat(inEthiopia(() -> this.credits.available(payer))).isEqualTo(etb("500.00"));
	}

	@Test
	void goodwillAboveTheThresholdWaitsForACheckerWhoDidNotGrantIt() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView pending = this.fixtures.goodwill(payer, "500.01");

		assertThat(pending.status()).isEqualTo(ServiceCreditGrantStatus.PENDING_APPROVAL);
		assertThat(pending.activatedAt()).isNull();
		assertThat(pending.expiresAt()).isNull();
		assertThat(timersOf(pending.id())).isEmpty();
		assertThat(this.events.stream(ServiceCreditGranted.class)).noneMatch(event -> event.grantId().equals(pending.id()));
		assertThat(inEthiopia(() -> this.credits.available(payer))).isEqualTo(etb("0.00"));

		assertThatThrownBy(() -> decide(pending, true, null, MAKER))
			.isInstanceOf(PromotionMakerCannotApproveException.class);
		assertThatThrownBy(() -> decide(pending, false, null, CHECKER))
			.isInstanceOfSatisfying(PromotionInvalidInputException.class,
					refused -> assertThat(refused.errors().getFirst().pointer()).isEqualTo("/note"));
		assertThatThrownBy(() -> inEthiopia(
				() -> this.admin.decide(pending.id(), pending.version() + 1, true, null, CHECKER)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		assertThat(this.fixtures.statusOf("service_credit_grants", pending.id())).isEqualTo("PENDING_APPROVAL");

		Instant approvedAt = NOW.plus(Duration.ofHours(3));
		this.clock.fixAt(approvedAt);
		ServiceCreditGrantView approved = decide(pending, true, null, CHECKER);

		assertThat(approved.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
		assertThat(approved.approvedBy()).isEqualTo(CHECKER_ID);
		assertThat(approved.activatedAt()).isEqualTo(approvedAt);
		assertThat(approved.expiresAt()).isEqualTo(approvedAt.plus(EXPIRY));
		assertThat(timersOf(pending.id())).containsEntry(ServiceCreditGrants.EXPIRY_ACTION, approvedAt.plus(EXPIRY));
		assertThat(timeline(pending.id())).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("PENDING_APPROVAL", "ACTIVE");
		assertThat(audited(pending.id())).containsExactly("promotions.service-credit.granted",
				"promotions.service-credit.grant-approved");
		assertThat(inEthiopia(() -> this.credits.available(payer))).isEqualTo(etb("500.01"));
		// Decided once only.
		assertThatThrownBy(() -> decide(approved, false, "Test note", CHECKER))
			.isInstanceOf(PromotionStateConflictException.class);
	}

	@Test
	void aRejectedGrantKeepsNoCreditAndItsNote() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView pending = this.fixtures.goodwill(payer, "800.00");

		ServiceCreditGrantView rejected = decide(pending, false, "Test note", CHECKER);

		assertThat(rejected.status()).isEqualTo(ServiceCreditGrantStatus.REJECTED);
		assertThat(rejected.remaining()).isEqualTo(etb("0.00"));
		assertThat(rejected.hasNote()).isTrue();
		assertThat(rejected.expiresAt()).isNull();
		assertThat(timersOf(pending.id())).isEmpty();
		assertThat(audited(pending.id())).containsExactly("promotions.service-credit.granted",
				"promotions.service-credit.grant-rejected");
		assertThat(auditDetails(pending.id())).doesNotContain("Test note");
	}

	// --- Idempotency and refusals ---

	@Test
	void theSameKeyAnswersTheFirstGrantAndAnotherRequestWithItIsRefused() {
		UUID payer = this.fixtures.newPayer();
		String key = "test-" + UuidV7.next();

		ServiceCreditGrantView first = grantGoodwill(payer, "100.00", key, "request one");
		ServiceCreditGrantView again = grantGoodwill(payer, "100.00", key, "request one");

		assertThat(again.id()).isEqualTo(first.id());
		assertThatThrownBy(() -> grantGoodwill(payer, "200.00", key, "request two"))
			.isInstanceOf(PromotionIdempotencyKeyReusedException.class);
		assertThat(grantCount(payer)).isEqualTo(1);
	}

	@Test
	void anAmountThatIsNotPositiveInTheMarketsCurrencyAtItsDecimalsIsRefusedBeforeAnythingIsWritten() {
		UUID payer = this.fixtures.newPayer();

		for (Money amount : List.of(etb("0.00"), etb("-5.00"), etb("10.005"), Money.of("100", "UGX"))) {
			String key = "test-" + UuidV7.next();
			assertThatThrownBy(() -> inEthiopia(() -> this.admin.grantGoodwill(payer, amount,
					GoodwillReason.OTHER, null, MAKER, key, "request " + amount.amount())))
				.as("%s", amount.amount())
				.isInstanceOfSatisfying(PromotionInvalidInputException.class,
						refused -> assertThat(refused.errors().getFirst().pointer()).isEqualTo("/amount"));
			// The refusal is kept with the key (noRollbackFor), and nothing else was written.
			assertThatThrownBy(() -> inEthiopia(() -> this.admin.grantGoodwill(payer, amount, GoodwillReason.OTHER, null,
					MAKER, key, "request " + amount.amount())))
				.isInstanceOf(PromotionRefusalReplayException.class);
		}
		assertThat(grantCount(payer)).isZero();
		assertThat(this.fixtures.count("select count(*) from service_credit_accounts where customer_id = :id",
				Map.of("id", payer))).isZero();
	}

	@Test
	void onlyStaffGrantGoodwill() {
		UUID payer = this.fixtures.newPayer();

		assertThatThrownBy(() -> inEthiopia(() -> this.admin.grantGoodwill(payer, etb("10.00"), GoodwillReason.OTHER,
				null, Actor.customer(payer.toString()), "test-" + UuidV7.next(), "request")))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(grantCount(payer)).isZero();
	}

	// --- Revocation ---

	@Test
	void revokingReleasesTheHoldsOnTheGrantAndForfeitsWhatRemains() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "300.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID hold = this.fixtures.applyCredit(invoice, payer, "100.00").panel().discounts().getFirst().id();
		ServiceCreditGrantView current = staffView(payer, grant.id());

		assertThatThrownBy(() -> inEthiopia(() -> this.admin.revoke(grant.id(), current.version() + 1,
				RevocationReason.GRANTED_IN_ERROR, null, CHECKER)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		ServiceCreditGrantView revoked = inEthiopia(() -> this.admin.revoke(grant.id(), current.version(),
				RevocationReason.GRANTED_IN_ERROR, "Test note", CHECKER));

		assertThat(revoked.status()).isEqualTo(ServiceCreditGrantStatus.REVOKED);
		assertThat(revoked.revocationReason()).isEqualTo(RevocationReason.GRANTED_IN_ERROR);
		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("REVOKED", "0.00", "0.00"));
		assertThat(this.fixtures.statusOf("invoice_discounts", hold)).isEqualTo("RELEASED");
		assertThat(releaseReason(hold)).isEqualTo("CREDIT_UNAVAILABLE");
		assertThat(audited(grant.id())).containsExactly("promotions.service-credit.granted",
				"promotions.service-credit.revoked");
		assertThat(auditDetails(grant.id())).contains("GRANTED_IN_ERROR").doesNotContain("Test note");
		assertThat(this.fixtures.panel(invoice, payer).creditAvailable()).isNull();
		assertThatThrownBy(() -> inEthiopia(() -> this.admin.revoke(grant.id(), revoked.version(),
				RevocationReason.OTHER, null, CHECKER)))
			.isInstanceOf(PromotionStateConflictException.class);
	}

	@Test
	void aUsedUpOrPendingGrantCannotBeRevoked() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView spent = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		this.fixtures.applyCredit(invoice, payer, null);
		commit(invoice);
		ServiceCreditGrantView exhausted = staffView(payer, spent.id());
		ServiceCreditGrantView pending = this.fixtures.goodwill(payer, "900.00");

		assertThat(exhausted.status()).isEqualTo(ServiceCreditGrantStatus.EXHAUSTED);
		assertThatThrownBy(() -> inEthiopia(() -> this.admin.revoke(spent.id(), exhausted.version(),
				RevocationReason.OTHER, null, CHECKER)))
			.isInstanceOf(PromotionStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.admin.revoke(pending.id(), pending.version(), RevocationReason.OTHER, null, CHECKER)))
			.isInstanceOf(PromotionStateConflictException.class);
		assertThat(this.fixtures.grantRow(spent.id())).isEqualTo(new PromotionsFixtures.GrantRow("EXHAUSTED", "0.00", "0.00"));
		assertThat(this.fixtures.statusOf("service_credit_grants", pending.id())).isEqualTo("PENDING_APPROVAL");
	}

	@Test
	void aGrantThatIsNotInTheMarketIsNotFound() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");

		assertThatThrownBy(() -> inUganda(
				() -> this.admin.revoke(grant.id(), grant.version(), RevocationReason.OTHER, null, CHECKER)))
			.isInstanceOf(ServiceCreditGrantNotFoundException.class);
		assertThat(inUganda(() -> this.credits.forStaff(payer)).grants()).isEmpty();
		assertThat(inUganda(() -> this.credits.available(payer))).isEqualTo(Money.zero("UGX"));
	}

	// --- Expiry and its reminder ---

	@Test
	void theExpiryTimerExpiresTheGrantReleasingItsHoldsAndForfeitingWhatRemains() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		InvoiceView invoice = this.fixtures.visitInvoice(payer, "1250.00");
		UUID hold = this.fixtures.applyCredit(invoice, payer, null).panel().discounts().getFirst().id();
		Timer timer = timer(grant.id(), ServiceCreditGrants.EXPIRY_ACTION);

		// Early: the handler throws and the engine retries.
		this.clock.fixAt(timer.dueAt().minusSeconds(1));
		assertThatThrownBy(() -> runTimer(timer)).isInstanceOf(IllegalStateException.class);
		assertThat(this.fixtures.statusOf("service_credit_grants", grant.id())).isEqualTo("ACTIVE");

		this.clock.fixAt(timer.dueAt());
		runTimer(timer);

		assertThat(this.fixtures.grantRow(grant.id())).isEqualTo(new PromotionsFixtures.GrantRow("EXPIRED", "0.00", "0.00"));
		assertThat(this.fixtures.statusOf("invoice_discounts", hold)).isEqualTo("RELEASED");
		assertThat(releaseReason(hold)).isEqualTo("CREDIT_UNAVAILABLE");
		assertThat(this.events.stream(ServiceCreditExpired.class).filter(event -> event.grantId().equals(grant.id())))
			.singleElement()
			.satisfies(event -> assertThat(event.customerId()).isEqualTo(payer));
		assertThat(timeline(grant.id())).extracting(StatusHistoryEntry::newStatus).containsExactly("ACTIVE", "EXPIRED");
		// Run again (at least once delivery): nothing more happens.
		runTimer(timer);
		assertThat(this.events.stream(ServiceCreditExpired.class).filter(event -> event.grantId().equals(grant.id())))
			.hasSize(1);
	}

	@Test
	void theExpiryHandlerNeverWaitsForACreditAccountARequestHolds() throws Exception {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		Timer timer = timer(grant.id(), ServiceCreditGrants.EXPIRY_ACTION);
		this.clock.fixAt(timer.dueAt());
		CreditAccountLock lock = new CreditAccountLock(this.jdbc, this.transactionManager);

		Object outcome = lock.whileHeld(payer, () -> {
			runTimer(timer);
			return "ran";
		});

		assertThat(outcome).isInstanceOf(CannotAcquireLockException.class);
		assertThat(this.fixtures.statusOf("service_credit_grants", grant.id())).isEqualTo("ACTIVE");
		runTimer(timer);
		assertThat(this.fixtures.statusOf("service_credit_grants", grant.id())).isEqualTo("EXPIRED");
	}

	@Test
	void theExpiryTimerLeavesAGrantThatEndedOtherwiseAlone() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView grant = this.fixtures.goodwill(payer, "100.00");
		Timer timer = timer(grant.id(), ServiceCreditGrants.EXPIRY_ACTION);
		inEthiopia(() -> this.admin.revoke(grant.id(), grant.version(), RevocationReason.ABUSE, null, CHECKER));

		this.clock.fixAt(timer.dueAt());
		runTimer(timer);

		assertThat(this.fixtures.statusOf("service_credit_grants", grant.id())).isEqualTo("REVOKED");
		assertThat(this.events.stream(ServiceCreditExpired.class)).noneMatch(event -> event.grantId().equals(grant.id()));
	}

	@Test
	void theReminderIsPublishedOnlyWhileTheGrantIsActiveWithCreditLeft() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView reminded = this.fixtures.goodwill(payer, "100.00");
		ServiceCreditGrantView revoked = this.fixtures.goodwill(payer, "50.00");
		inEthiopia(() -> this.admin.revoke(revoked.id(), revoked.version(), RevocationReason.OTHER, null, CHECKER));
		Timer reminder = timer(reminded.id(), ServiceCreditGrants.REMINDER_ACTION);
		Timer notReminded = timer(revoked.id(), ServiceCreditGrants.REMINDER_ACTION);

		this.clock.fixAt(reminder.dueAt());
		runTimer(reminder);
		runTimer(notReminded);

		assertThat(this.events.stream(ServiceCreditExpiring.class).filter(event -> event.customerId().equals(payer)))
			.singleElement()
			.satisfies(event -> {
				assertThat(event.grantId()).isEqualTo(reminded.id());
				assertThat(event.expiresAt()).isEqualTo(NOW.plus(EXPIRY));
			});
		// Sent through the communications module, with the market's texts.
		ServiceCreditExpiring sent = this.events.stream(ServiceCreditExpiring.class)
			.filter(event -> event.customerId().equals(payer))
			.findFirst()
			.orElseThrow();
		NotificationService notifications = this.context.getBean(NotificationService.class);
		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> inEthiopia(() -> notifications.find(sent.eventId(), ServiceCreditExpiryNotices.TYPE,
					Recipient.customer(payer))).isPresent());
	}

	// --- The published grant API ---

	@Test
	void anotherModuleGrantsGuaranteeCreditOnceForAKey() {
		UUID payer = this.fixtures.newPayer();
		UUID claim = UuidV7.next();
		String key = "test-" + UuidV7.next();

		ServiceCreditGrantView grant = inEthiopia(
				() -> this.credits.grant(payer, etb("150.00"), ServiceCreditSource.GUARANTEE, claim, key));
		ServiceCreditGrantView again = inEthiopia(
				() -> this.credits.grant(payer, etb("150.00"), ServiceCreditSource.GUARANTEE, claim, key));

		assertThat(grant.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
		assertThat(grant.source()).isEqualTo(ServiceCreditSource.GUARANTEE);
		assertThat(grant.sourceReference()).isEqualTo(claim);
		assertThat(grant.grantedBy()).isNull();
		assertThat(grant.expiresAt()).isEqualTo(NOW.plus(EXPIRY));
		assertThat(again.id()).isEqualTo(grant.id());
		assertThatThrownBy(() -> inEthiopia(
				() -> this.credits.grant(payer, etb("151.00"), ServiceCreditSource.GUARANTEE, claim, key)))
			.isInstanceOf(IllegalStateException.class);
		assertThat(grantCount(payer)).isEqualTo(1);
	}

	@Test
	void thePublishedGrantTakesOnlyGuaranteeCreditInTheCallersMarket() {
		UUID payer = this.fixtures.newPayer();

		for (ServiceCreditSource source : List.of(ServiceCreditSource.GOODWILL, ServiceCreditSource.REFERRAL_REFERRER,
				ServiceCreditSource.REFERRAL_REFERRED, ServiceCreditSource.RESTORED, ServiceCreditSource.HELD_VISIT)) {
			assertThatThrownBy(() -> inEthiopia(
					() -> this.credits.grant(payer, etb("10.00"), source, UuidV7.next(), "test-" + UuidV7.next())))
				.as("%s", source)
				.isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> inEthiopia(() -> this.credits.grant(payer, etb("10.005"),
				ServiceCreditSource.GUARANTEE, UuidV7.next(), "test-" + UuidV7.next())))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> this.credits.grant(payer, etb("10.00"), ServiceCreditSource.GUARANTEE, UuidV7.next(),
				"test-" + UuidV7.next()))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThat(grantCount(payer)).isZero();
	}

	/**
	 * Credit for a paid visit an unpaid hold took away (Plan P1.R1-3): one HELD_VISIT grant per
	 * visit, the visit as its reference, expiring after the guarantee period for now (OPEN-QUESTION).
	 */
	@Test
	void aHeldVisitIsCreditedOnceWithTheGuaranteeExpiry() {
		UUID payer = this.fixtures.newPayer();
		UUID visit = UuidV7.next();

		ServiceCreditGrantView grant = inEthiopia(() -> this.credits.grantHeldVisit(payer, etb("1250.00"), visit));
		ServiceCreditGrantView again = inEthiopia(() -> this.credits.grantHeldVisit(payer, etb("1250.00"), visit));

		assertThat(grant.source()).isEqualTo(ServiceCreditSource.HELD_VISIT);
		assertThat(grant.status()).isEqualTo(ServiceCreditGrantStatus.ACTIVE);
		assertThat(grant.sourceReference()).isEqualTo(visit);
		assertThat(grant.amount()).isEqualTo(etb("1250.00"));
		assertThat(grant.expiresAt()).isEqualTo(NOW.plus(EXPIRY));
		assertThat(again.id()).isEqualTo(grant.id());
		assertThat(this.jdbc.sql("select idempotency_key from service_credit_grants where id = :id")
			.param("id", grant.id())
			.query(String.class)
			.single()).isEqualTo("unpaid-hold:" + visit);
		assertThat(grantCount(payer)).isEqualTo(1);
		assertThat(inEthiopia(() -> this.credits.available(payer))).isEqualTo(etb("1250.00"));
	}

	// --- What the customer and staff see ---

	@Test
	void theCustomerSeesActiveGrantsAndRecentlyFinishedOnesStaffSeeEveryGrant() {
		UUID payer = this.fixtures.newPayer();
		ServiceCreditGrantView active = this.fixtures.goodwill(payer, "100.00");
		ServiceCreditGrantView pending = this.fixtures.goodwill(payer, "600.00");
		ServiceCreditGrantView revoked = this.fixtures.goodwill(payer, "50.00");
		inEthiopia(() -> this.admin.revoke(revoked.id(), revoked.version(), RevocationReason.OTHER, null, CHECKER));
		ServiceCreditGrantView rejectedPending = this.fixtures.goodwill(payer, "700.00");
		decide(rejectedPending, false, "Test note", CHECKER);

		ServiceCreditsView mine = inEthiopia(() -> this.credits.forCustomer(payer));

		assertThat(mine.grants()).extracting(ServiceCreditGrantView::id).containsExactly(revoked.id(), active.id());
		assertThat(mine.available()).isEqualTo(etb("100.00"));
		assertThat(mine.held()).isEqualTo(etb("0.00"));
		assertThat(mine.nextExpiry()).isEqualTo(new ServiceCreditsView.Expiry(etb("100.00"), NOW.plus(EXPIRY)));
		assertThat(inEthiopia(() -> this.credits.forStaff(payer)).grants()).extracting(ServiceCreditGrantView::id)
			.containsExactly(rejectedPending.id(), revoked.id(), pending.id(), active.id());

		// A year and a day on: the finished grant is no longer listed, the ACTIVE one (not yet
		// expired by its timer) still is, and nothing is spendable.
		this.clock.fixAt(NOW.plus(Duration.ofDays(366)));
		ServiceCreditsView later = inEthiopia(() -> this.credits.forCustomer(payer));

		assertThat(later.grants()).extracting(ServiceCreditGrantView::id).containsExactly(active.id());
		assertThat(later.available()).isEqualTo(etb("0.00"));
		assertThat(later.nextExpiry()).isNull();
	}

	// --- Helpers ---

	private ServiceCreditGrantView grantGoodwill(UUID payer, String amount, String key, String request) {
		this.fixtures.trackCustomer(payer);
		return inEthiopia(() -> this.admin.grantGoodwill(payer, etb(amount), GoodwillReason.DELAY, null, MAKER, key,
				request));
	}

	private ServiceCreditGrantView decide(ServiceCreditGrantView grant, boolean approve, @Nullable String note,
			Actor actor) {
		long version = staffView(grant.customerId(), grant.id()).version();
		return inEthiopia(() -> this.admin.decide(grant.id(), version, approve, note, actor));
	}

	private ServiceCreditGrantView staffView(UUID customerId, UUID grantId) {
		return inEthiopia(() -> this.credits.forStaff(customerId))
			.grants()
			.stream()
			.filter(grant -> grant.id().equals(grantId))
			.findFirst()
			.orElseThrow();
	}

	private Map<String, Instant> timersOf(UUID grantId) {
		Map<String, Instant> due = new java.util.HashMap<>();
		inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(ServiceCreditGrants.TARGET_TYPE, grantId)))
			.forEach(timer -> due.put(timer.action(), timer.dueAt()));
		return due;
	}

	private Timer timer(UUID grantId, String action) {
		return inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(ServiceCreditGrants.TARGET_TYPE, grantId)))
			.stream()
			.filter(timer -> timer.action().equals(action))
			.findFirst()
			.orElseThrow();
	}

	private void runTimer(Timer timer) {
		TimerHandler handler = this.handlers.stream()
			.filter(candidate -> candidate.action().equals(timer.action()))
			.findFirst()
			.orElseThrow();
		this.fixtures.inTransaction(() -> {
			handler.handle(timer);
			return null;
		});
	}

	private void commit(InvoiceView invoice) {
		this.fixtures.inTransaction(() -> {
			InvoiceView current = this.invoices.get(invoice.id());
			return this.discountSource.commitHeld(current, this.discountSource.heldDiscounts(current),
					(reason, amount) -> this.invoices.issueCreditNote(invoice.id(), reason, amount, Actor.system("test"),
							"test"));
		});
	}

	private List<StatusHistoryEntry> timeline(UUID grantId) {
		return inEthiopia(() -> this.history.timeline(ETHIOPIA, ServiceCreditGrantLifecycle.RECORD_TYPE, grantId));
	}

	private List<String> audited(UUID grantId) {
		return this.jdbc.sql("select action from audit_log where target_id = :id order by chain_seq")
			.param("id", grantId.toString())
			.query(String.class)
			.list();
	}

	private String auditDetails(UUID grantId) {
		return String.join("\n", this.jdbc.sql("select details::text from audit_log where target_id = :id order by chain_seq")
			.param("id", grantId.toString())
			.query(String.class)
			.list());
	}

	private long grantCount(UUID customerId) {
		return this.fixtures.count("select count(*) from service_credit_grants where customer_id = :id",
				Map.of("id", customerId));
	}

	private String releaseReason(UUID discountId) {
		return this.jdbc.sql("select release_reason from invoice_discounts where id = :id")
			.param("id", discountId)
			.query(String.class)
			.single();
	}

}
