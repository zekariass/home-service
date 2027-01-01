package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.ledger.EarningPayLine;
import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A completed visit's earnings (Plan P1.F1 "done when": "A completed visit moves the provider's
 * earning from pending to available after the configured window"): completing the visit records
 * the lead's pay from the pay book as a PENDING earning, and the ledger's release timer makes it
 * AVAILABLE when the window (the ILLUSTRATIVE three days) has passed, not before. A GPS check-in
 * still awaiting verification holds the earning past the window, and verifying it releases it. The
 * pay book is published here with ILLUSTRATIVE values (Design §5.2): ETB 60.00 an hour and a ETB
 * 40.00 transport allowance.
 */
@IntegrationTest
class VisitEarningsIntegrationTest {

	/** Tuesday 5 September 2028, 09:00 in Addis Ababa: no public holiday. */
	static final Instant START = Instant.parse("2028-09-05T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	/** The ledger's ILLUSTRATIVE dispute window (LedgerPolicy.ILLUSTRATIVE). */
	static final Duration WINDOW = Duration.ofDays(3);

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000f1a01");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-test-f1-maker"), "test");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-test-f1-checker"), "test");

	@Autowired
	ApplicationContext context;

	@Autowired
	ProviderVisitService providerVisits;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	EarningsService earnings;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	Timers timers;

	@Autowired
	TestClock clock;

	@Autowired
	VisitEarnings visitEarnings;

	@Autowired
	TransactionTemplate transactions;

	FulfilmentTestData data;

	ConfigVersion payBook;

	/** The providers of the test, whose earnings' release timers are deleted afterwards. */
	final List<UUID> providers = new ArrayList<>();

	UUID occurrence;

	UUID leadAccount;

	UUID lead;

	FulfilmentTestData.Team team;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(START.minus(Duration.ofDays(3)));
		this.data = new FulfilmentTestData(this.context);
		this.payBook = publishPayBook();
		UUID payer = UuidV7.next();
		this.occurrence = this.data.occurrence(payer, payer, START, LENGTH);
		this.leadAccount = UuidV7.next();
		this.lead = this.data.provider(this.leadAccount, "Abebe");
		this.providers.add(this.lead);
		this.team = this.data.team(this.occurrence, this.payBook.ref().toString(), this.payBook.content().hash(),
				"test-cleaner", this.lead);
		this.data.confirm(this.occurrence);
	}

	@AfterEach
	void tearDown() {
		// Earnings are append-only; their release timers are not.
		this.data.jdbc()
			.sql("DELETE FROM shared_timer WHERE target_type = 'ledger.earning' AND target_id IN "
					+ "(SELECT id FROM ledger_earnings WHERE provider_id IN (:ids))")
			.param("ids", this.providers)
			.update();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void aCompletedVisitsEarningBecomesAvailableAfterTheWindow() {
		completeByStaff(this.occurrence);

		EarningView earning = awaitEarning();
		Instant completedAt = START.plus(LENGTH);
		assertThat(earning.status()).isEqualTo(EarningStatus.PENDING);
		assertThat(earning.reference()).isEqualTo(LedgerReference.of("assignment.assignment", this.team.leadAssignmentId()));
		assertThat(earning.occurrenceId()).isEqualTo(this.occurrence);
		assertThat(earning.assignmentId()).isEqualTo(this.team.leadAssignmentId());
		assertThat(earning.gross()).isEqualTo(Money.of("220.00", "ETB"));
		assertThat(earning.payLines()).containsExactly(
				new EarningPayLine("standard-hourly", PayRuleType.HOURLY_RATE, Money.of("180.00", "ETB"), 180),
				new EarningPayLine("transport", PayRuleType.ALLOWANCE, Money.of("40.00", "ETB"), null));
		assertThat(earning.workCompletedAt()).isEqualTo(completedAt);
		assertThat(earning.availableAt()).isEqualTo(completedAt.plus(WINDOW));
		assertThat(earning.onHold()).isFalse();

		// The completion path again (a second delivery of COMPLETED) records nothing new.
		int postings = inEthiopia(() -> this.earnings.postingsOf(earning.id())).size();
		assertThat(recordAgain(this.occurrence)).isEqualTo(1);
		assertThat(inEthiopia(() -> this.earnings.earningsOf(this.lead))).extracting(EarningView::id)
			.containsExactly(earning.id());
		assertThat(inEthiopia(() -> this.earnings.postingsOf(earning.id()))).hasSize(postings);

		// Just before the window ends the earning stays PENDING; once it has ended, the timer releases it.
		this.clock.fixAt(earning.availableAt().minusSeconds(1));
		await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10))
			.until(() -> statusOf(earning) == EarningStatus.PENDING);
		this.clock.fixAt(earning.availableAt());
		await().atMost(Duration.ofSeconds(30)).until(() -> statusOf(earning) == EarningStatus.AVAILABLE);
	}

	@Test
	void aGpsCheckInAwaitingVerificationHoldsTheEarningUntilItIsVerified() {
		this.clock.fixAt(START.minus(Duration.ofMinutes(10)));
		ProviderCheckIn gps = new ProviderCheckIn(CheckInMethod.GPS, null,
				new ProviderCheckIn.GpsFix(8.99512345, 38.80087654, 12.4, this.clock.instant().minusSeconds(60)),
				GpsFallbackReason.CUSTOMER_NOT_PRESENT, Set.of(), null);
		ProviderVisitView arrived = inEthiopia(
				() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence, gps, key(), path()));
		assertThat(arrived.checkIn().verification()).isEqualTo(CheckInVerification.PENDING_VERIFICATION);
		this.clock.fixAt(START);
		inEthiopia(() -> this.providerVisits.start(this.leadAccount, this.occurrence, null, key(), path()));
		this.clock.fixAt(START.plus(LENGTH));
		inEthiopia(() -> this.providerVisits.complete(this.leadAccount, this.occurrence, List.of(), "Done", null, key(),
				path()));

		EarningView earning = awaitEarning();
		assertThat(earning.status()).isEqualTo(EarningStatus.PENDING);
		assertThat(earning.onHold()).isTrue();

		// The window ends and the timer fires, but the check-in still holds the earning.
		this.clock.fixAt(earning.availableAt().plusSeconds(1));
		await().atMost(Duration.ofSeconds(30))
			.until(() -> inEthiopia(() -> this.timers.findByTarget(TimerTarget.of("ledger.earning", earning.id())))
				.stream()
				.noneMatch(timer -> timer.status() == TimerStatus.SCHEDULED));
		assertThat(statusOf(earning)).isEqualTo(EarningStatus.PENDING);

		// Operations verify the check-in: the earning is released in the same transaction.
		long version = inEthiopia(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		inEthiopia(() -> this.staffVisits.decideCheckIn(this.occurrence, version, true, "Customer confirmed by phone",
				STAFF_USER));
		EarningView released = inEthiopia(() -> this.earnings.getEarning(earning.id()));
		assertThat(released.status()).isEqualTo(EarningStatus.AVAILABLE);
		assertThat(released.onHold()).isFalse();

		// The completion path again: no second earning, and the verified check-in holds nothing.
		recordAgain(this.occurrence);
		assertThat(inEthiopia(() -> this.earnings.earningsOf(this.lead))).singleElement().satisfies(again -> {
			assertThat(again.id()).isEqualTo(earning.id());
			assertThat(again.status()).isEqualTo(EarningStatus.AVAILABLE);
			assertThat(again.onHold()).isFalse();
		});
	}

	/**
	 * The ledger refuses one assignment's earning (its source key was recorded with other content):
	 * that assignment is counted unpaid, and the visit's other provider is paid all the same.
	 */
	@Test
	void aRefusedEarningLeavesTheOtherAssignmentsOfTheVisitPaid() {
		UUID payer = UuidV7.next();
		UUID visit = this.data.occurrence(payer, payer, START.plus(Duration.ofDays(1)), LENGTH);
		UUID refusedLead = this.data.provider(UuidV7.next(), "Almaz");
		UUID helper = this.data.provider(UuidV7.next(), "Bekele");
		this.providers.addAll(List.of(refusedLead, helper));
		FulfilmentTestData.Team crew = this.data.team(visit, this.payBook.ref().toString(),
				this.payBook.content().hash(), "test-cleaner", refusedLead, helper);
		this.data.confirm(visit);
		// The lead's source key (PayResult.sourceKey) already recorded with another amount.
		EarningView conflicting = inEthiopia(() -> this.earnings.recordEarning(
				new NewEarning("assignment:" + crew.leadAssignmentId() + ":occurrence:" + visit + ":pay", refusedLead,
						LedgerReference.of("assignment.assignment", crew.leadAssignmentId()), "pay-rule-v1",
						Money.of("999.00", "ETB"), START),
				Actor.system("test-pay-rules"), "test"));
		double unpaidBefore = unpaidCount("LEDGER_IDEMPOTENCY_CONFLICT");

		completeByStaff(visit, START.plus(Duration.ofDays(1)));

		await().atMost(Duration.ofSeconds(30)).until(() -> !inEthiopia(() -> this.earnings.earningsOf(helper)).isEmpty());
		assertThat(inEthiopia(() -> this.earnings.earningsOf(helper))).singleElement().satisfies(paid -> {
			assertThat(paid.assignmentId()).isEqualTo(crew.helperAssignmentIds().getFirst());
			assertThat(paid.status()).isEqualTo(EarningStatus.PENDING);
		});
		assertThat(inEthiopia(() -> this.earnings.earningsOf(refusedLead))).extracting(EarningView::id)
			.containsExactly(conflicting.id());
		await().atMost(Duration.ofSeconds(10))
			.untilAsserted(() -> assertThat(unpaidCount("LEDGER_IDEMPOTENCY_CONFLICT")).isEqualTo(unpaidBefore + 1));
	}

	private void completeByStaff(UUID occurrenceId) {
		completeByStaff(occurrenceId, START);
	}

	/** Staff record the check-in, the start and the completion of a visit starting at {@code start}. */
	private void completeByStaff(UUID occurrenceId, Instant start) {
		this.clock.fixAt(start.minus(Duration.ofMinutes(10)));
		long version = inEthiopia(() -> this.staffVisits.get(occurrenceId)).lockVersion();
		StaffVisitView arrived = inEthiopia(() -> this.staffVisits.recordCheckIn(occurrenceId, version,
				start.minus(Duration.ofMinutes(10)), StaffConfirmationChannel.CALL_WITH_CUSTOMER, Set.of(),
				"Customer confirmed", STAFF_USER));
		this.clock.fixAt(start.plus(LENGTH).plus(Duration.ofMinutes(5)));
		StaffVisitView started = inEthiopia(() -> this.staffVisits.recordProgress(occurrenceId, arrived.lockVersion(),
				StaffProgressEvent.START, start, "Provider called", STAFF_USER));
		inEthiopia(() -> this.staffVisits.recordProgress(occurrenceId, started.lockVersion(),
				StaffProgressEvent.COMPLETE, start.plus(LENGTH), "Done", STAFF_USER));
	}

	/** The completion path run again, as a second delivery of the COMPLETED event would. */
	private int recordAgain(UUID occurrenceId) {
		Integer recorded = inEthiopia(
				() -> this.transactions.execute(status -> this.visitEarnings.record(occurrenceId)));
		return (recorded != null) ? recorded : 0;
	}

	private double unpaidCount(String outcome) {
		MeterRegistry registry = this.context.getBeanProvider(MeterRegistry.class).getIfAvailable();
		assertThat(registry).as("a meter registry").isNotNull();
		Counter counter = registry.find(VisitEarnings.UNPAID).tag("outcome", outcome).counter();
		return (counter != null) ? counter.count() : 0;
	}

	private EarningView awaitEarning() {
		await().atMost(Duration.ofSeconds(30))
			.until(() -> !inEthiopia(() -> this.earnings.earningsOf(this.lead)).isEmpty());
		return inEthiopia(() -> this.earnings.earningsOf(this.lead)).getFirst();
	}

	private EarningStatus statusOf(EarningView earning) {
		return inEthiopia(() -> this.earnings.getEarning(earning.id())).status();
	}

	private ConfigVersion publishPayBook() {
		ConfigType type = this.configTypes.stream()
			.filter(candidate -> candidate.name().equals("ledger.pay-book"))
			.findFirst()
			.orElseThrow();
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(type, "test-f1-" + UuidV7.next(),
				ConfigContent.parse(LateCancellationIntegrationTest.PAY_BOOK), "illustrative values for tests", MAKER));
		MarketScope.run(ETHIOPIA, () -> this.versions.submitForApproval(type, draft.id(), null, MAKER));
		return inEthiopia(() -> this.versions.approve(type, draft.id(), CHECKER));
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	private String path() {
		return "/api/v1/provider/visits/" + this.occurrence + "/check-in";
	}

	private static <T> T inEthiopia(Supplier<T> action) {
		return MarketScope.call(ETHIOPIA, action::get);
	}

}
