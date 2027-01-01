package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.provider.ProviderEligibilityChanged;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.support.FirstVisitReviewDecision;
import com.homeservice.api.support.FirstVisitReviewMethod;
import com.homeservice.api.support.FirstVisitReviewResult;
import com.homeservice.api.support.FirstVisitReviewService;
import com.homeservice.api.support.FirstVisitReviewStatus;
import com.homeservice.api.support.FirstVisitReviewView;
import com.homeservice.api.support.SafeguardingTestData;

/**
 * The safeguarding rules of Plan P1.S1-2 with assignment (support.yaml IMPLEMENTATION STATUS
 * P1.S1-2): the first three enhanced-tier visits of a provider with a household each get a review
 * due 24 hours after the visit, counted by visit order (Q7); a review more than 48 hours overdue
 * blocks the provider's next visit with that household and releases the one already accepted (Q7,
 * decided 2027-01-01); a CONCERNS finding hides the provider from new enhanced-tier work until the
 * officer approves it or the finding done again has no concerns (Q8); and a check lapsing by time
 * releases the provider from the visits from the lapse date on, keeping earlier ones, with the
 * provider reminded once 30 days before and a daily sweep scheduling missing timers (owner decision
 * 2027-01-01). Fake data only.
 */
@IntegrationTest
class SafeguardingReviewsIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Wednesday 4 May 2033, 10:00 to 12:00 in Addis Ababa (07:00 to 09:00 UTC). */
	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 4);

	static final Instant STARTS = Instant.parse("2033-05-04T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	static final Actor RECORDER = Actor.staff(UuidV7.next().toString());

	static final Actor OFFICER = Actor.staff(UuidV7.next().toString());

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	ProviderJobService jobs;

	@Autowired
	StaffingService staffing;

	@Autowired
	AgreementService agreements;

	@Autowired
	FirstVisitReviewService reviews;

	@Autowired
	SafeguardingGate gate;

	@Autowired
	Timers timers;

	@Autowired
	List<TimerHandler> handlers;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	SafeguardingTestData safeguarding;

	String care;

	UUID household;

	UUID provider;

	UUID account;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.safeguarding = new SafeguardingTestData(this.context);
		this.care = this.data.providers.enhancedService(NOW);
		this.household = UuidV7.next();
		this.provider = cleared("Near", NOW);
		this.account = link(this.provider);
	}

	@AfterEach
	void tearDown() {
		this.safeguarding.deleteAll();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// Q7: three reviews, each due 24 hours after the visit

	@Test
	void theFirstThreeVisitsWithAHouseholdEachGetAReviewDue24HoursAfterTheVisit() {
		List<UUID> visits = new ArrayList<>();
		for (int day = 0; day < 4; day++) {
			visits.add(visit(this.household, VISIT_DAY.plusDays(day)));
		}
		this.safeguarding.approved(this.provider, agreementOf(visits.getFirst()), RECORDER, OFFICER);
		List<UUID> accepted = visits.stream().map(this::accept).toList();
		awaitListeners(accepted);

		List<FirstVisitReviewView> found = reviewsOf(this.provider);

		assertThat(found).hasSize(3);
		assertThat(found).extracting(FirstVisitReviewView::visitNumber).containsExactlyInAnyOrder(1, 2, 3);
		assertThat(found).extracting(FirstVisitReviewView::occurrenceId)
			.containsExactlyInAnyOrderElementsOf(visits.subList(0, 3));
		assertThat(found).allSatisfy(review -> {
			assertThat(review.status()).isEqualTo(FirstVisitReviewStatus.PENDING);
			assertThat(review.dueBy()).isEqualTo(review.visitEndsAt().plus(Duration.ofHours(24)));
			assertThat(review.customerId()).isEqualTo(this.household);
		});
		assertThat(found).extracting(FirstVisitReviewView::assignmentId).doesNotContain(accepted.get(3));
	}

	@Test
	void aVisitAcceptedLaterButEarlierInTimeIsReviewedToo() {
		// Thursday, Friday and Monday accepted first, then the Wednesday before them (weekdays only).
		UUID thursday = visit(this.household, VISIT_DAY.plusDays(1));
		UUID friday = visit(this.household, VISIT_DAY.plusDays(2));
		UUID monday = visit(this.household, VISIT_DAY.plusDays(5));
		UUID wednesday = visit(this.household, VISIT_DAY);
		this.safeguarding.approved(this.provider, agreementOf(thursday), RECORDER, OFFICER);
		awaitListeners(List.of(accept(thursday), accept(friday), accept(monday)));
		assertThat(reviewsOf(this.provider)).hasSize(3);

		awaitListeners(List.of(accept(wednesday)));

		assertThat(reviewsOf(this.provider)).extracting(FirstVisitReviewView::occurrenceId)
			.as("the earliest visit is among the first three by time")
			.contains(wednesday);
	}

	// Q7: more than 48 hours overdue blocks the next visit, and releases the visits already accepted

	@Test
	void aReviewMoreThan48HoursOverdueBlocksAndReleasesTheProvidersNextVisitWithTheHousehold() {
		UUID first = visit(this.household, VISIT_DAY);
		UUID next = visit(this.household, VISIT_DAY.plusDays(10));
		UUID later = visit(this.household, VISIT_DAY.plusDays(11));
		this.safeguarding.approved(this.provider, agreementOf(first), RECORDER, OFFICER);
		awaitListeners(List.of(accept(first)));
		FirstVisitReviewView review = reviewsOf(this.provider).getFirst();
		Timer overdue = reviewTimer(review, "support.first-visit-review-overdue:");
		claim(reviewTimer(review, "support.first-visit-review-due:"));
		claim(overdue);
		Instant blocks = review.dueBy().plus(Duration.ofHours(48));
		assertThat(review.dueBy()).isEqualTo(ENDS.plus(Duration.ofHours(24)));
		assertThat(overdue.dueAt()).isEqualTo(blocks);

		this.clock.fixAt(blocks.minus(Duration.ofMinutes(1)));
		assertThat(cleared(this.household)).as("overdue, but not yet 48 hours").isTrue();
		UUID nextAssignment = accept(next);
		assertThat(slotAttention(next)).doesNotContain(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
		assertThat(inMarket(() -> this.jobs.job(this.account, nextAssignment)).detailsStatus())
			.isEqualTo(MyJobDetailsStatus.NOT_YET_RELEASED);

		this.clock.fixAt(blocks.plus(Duration.ofMinutes(1)));
		assertThat(cleared(this.household)).as("more than 48 hours overdue").isFalse();
		assertRefused(later, "safeguarding_requirement_not_met");
		assertThat(slotAttention(next)).as("the next visit is flagged for staff")
			.contains(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
		assertThat(inMarket(() -> this.jobs.job(this.account, nextAssignment)).detailsStatus())
			.isEqualTo(MyJobDetailsStatus.WITHHELD);

		fire(overdue);
		awaitListeners(List.of(review.id()));

		AssignmentView released = inMarket(() -> this.assignments.get(nextAssignment));
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.FIRST_VISIT_REVIEW_OVERDUE);
		assertThat(inMarket(() -> this.agreements.occurrence(next)).status().isOpen())
			.as("the visit stays open, nothing is cancelled")
			.isTrue();

		recordFinding(review, FirstVisitReviewResult.NO_CONCERNS);
		assertThat(cleared(this.household)).as("recording the finding lifts the block").isTrue();
		assertThat(status(nextAssignment)).as("but restores nothing").isEqualTo(AssignmentStatus.RELEASED);
	}

	@Test
	void aReviewRecordedInTimeKeepsTheNextVisit() {
		UUID first = visit(this.household, VISIT_DAY);
		UUID next = visit(this.household, VISIT_DAY.plusDays(10));
		this.safeguarding.approved(this.provider, agreementOf(first), RECORDER, OFFICER);
		awaitListeners(List.of(accept(first)));
		FirstVisitReviewView review = reviewsOf(this.provider).getFirst();
		Timer overdue = reviewTimer(review, "support.first-visit-review-overdue:");
		claim(reviewTimer(review, "support.first-visit-review-due:"));
		claim(overdue);
		UUID nextAssignment = accept(next);
		this.clock.fixAt(ENDS.plus(Duration.ofHours(1)));
		recordFinding(review, FirstVisitReviewResult.NO_CONCERNS);

		this.clock.fixAt(overdue.dueAt().plus(Duration.ofMinutes(1)));
		fire(overdue);

		assertThat(published("FirstVisitReviewOverdue", review.id())).isZero();
		assertThat(status(nextAssignment)).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	// Q8: concerns hide the provider from new enhanced-tier work until the officer acts

	@Test
	void aConcernHidesTheProviderFromNewEnhancedTierWorkUntilTheOfficerActs() {
		UUID first = visit(this.household, VISIT_DAY);
		UUID kept = visit(this.household, VISIT_DAY.plusDays(1));
		UUID otherHousehold = UuidV7.next();
		UUID elsewhere = visit(otherHousehold, VISIT_DAY.plusDays(2));
		this.safeguarding.approved(this.provider, agreementOf(first), RECORDER, OFFICER);
		this.safeguarding.approved(this.provider, agreementOf(elsewhere), RECORDER, OFFICER);
		UUID firstAssignment = accept(first);
		UUID keptAssignment = accept(kept);
		awaitListeners(List.of(firstAssignment, keptAssignment));
		FirstVisitReviewView review = reviewOf(firstAssignment);
		this.clock.fixAt(ENDS.plus(Duration.ofHours(1)));

		FirstVisitReviewView concerns = recordFinding(review, FirstVisitReviewResult.CONCERNS);

		assertRefused(elsewhere, "safeguarding_requirement_not_met");
		assertThat(status(keptAssignment)).as("accepted work stays").isEqualTo(AssignmentStatus.ACCEPTED);
		assertThatExceptionOfType(AccessNotPermittedException.class)
			.as("the recorder and performer cannot decide it")
			.isThrownBy(() -> inMarket(() -> this.reviews.decide(RECORDER, concerns.id(), concerns.lockVersion(),
					FirstVisitReviewDecision.APPROVE, null)));
		assertRefused(elsewhere, "safeguarding_requirement_not_met");

		FirstVisitReviewView escalated = decide(OFFICER, concerns, FirstVisitReviewDecision.ESCALATE);

		assertThat(escalated.status()).isEqualTo(FirstVisitReviewStatus.ESCALATED);
		assertRefused(elsewhere, "safeguarding_requirement_not_met");
		assertThatExceptionOfType(AccessNotPermittedException.class)
			.as("nor can they approve it once escalated")
			.isThrownBy(() -> decide(RECORDER, escalated, FirstVisitReviewDecision.APPROVE));

		FirstVisitReviewView approved = decide(OFFICER, escalated, FirstVisitReviewDecision.APPROVE);

		assertThat(approved.status()).isEqualTo(FirstVisitReviewStatus.APPROVED);
		assertThat(offer(elsewhere).providerId()).as("the officer has approved it").isEqualTo(this.provider);
	}

	@Test
	void aReturnedConcernHoldsUntilTheFindingDoneAgainHasNoConcerns() {
		UUID first = visit(this.household, VISIT_DAY);
		UUID otherHousehold = UuidV7.next();
		UUID elsewhere = visit(otherHousehold, VISIT_DAY.plusDays(2));
		this.safeguarding.approved(this.provider, agreementOf(first), RECORDER, OFFICER);
		this.safeguarding.approved(this.provider, agreementOf(elsewhere), RECORDER, OFFICER);
		UUID firstAssignment = accept(first);
		awaitListeners(List.of(firstAssignment));
		FirstVisitReviewView review = reviewOf(firstAssignment);
		this.clock.fixAt(ENDS.plus(Duration.ofHours(1)));
		FirstVisitReviewView concerns = recordFinding(review, FirstVisitReviewResult.CONCERNS);

		FirstVisitReviewView returned = decide(OFFICER, concerns, FirstVisitReviewDecision.RETURN);

		assertThat(returned.status()).isEqualTo(FirstVisitReviewStatus.PENDING);
		assertThat(returned.decision()).isNotNull();
		assertRefused(elsewhere, "safeguarding_requirement_not_met");

		FirstVisitReviewView redone = recordFinding(returned, FirstVisitReviewResult.NO_CONCERNS);

		assertThat(redone.status()).isEqualTo(FirstVisitReviewStatus.AWAITING_APPROVAL);
		assertThat(redone.decision()).as("the returned decision is not the new finding's").isNull();
		assertThat(offer(elsewhere).providerId()).as("the finding done again has no concerns")
			.isEqualTo(this.provider);
	}

	// Lapse by time: released from the visits from the lapse date on; reminded once

	@Test
	void aCheckLapsingByTimeReleasesTheProviderFromVisitsFromTheLapseDateAndKeepsEarlierOnes() {
		// Checks recorded on 4 May 2032: their 12-month re-verification (Q3) lapses on 4 May 2033,
		// from 00:00 in Addis Ababa (3 May, 21:00 UTC).
		UUID lapsing = cleared("Lapsing", Instant.parse("2032-05-04T06:00:00Z"));
		UUID lapsingAccount = link(lapsing);
		Instant lapsesAt = Instant.parse("2033-05-03T21:00:00Z");
		UUID before = visit(this.household, VISIT_DAY.minusDays(1));
		UUID onTheDay = visit(this.household, VISIT_DAY);
		UUID otherHousehold = UuidV7.next();
		UUID elsewhere = visit(otherHousehold, VISIT_DAY.plusDays(1));
		this.safeguarding.approved(lapsing, agreementOf(before), RECORDER, OFFICER);
		this.safeguarding.approved(lapsing, agreementOf(elsewhere), RECORDER, OFFICER);
		UUID keptAssignment = accept(lapsing, lapsingAccount, before);
		UUID releasedAssignment = accept(lapsing, lapsingAccount, onTheDay);
		UUID elsewhereAssignment = accept(lapsing, lapsingAccount, elsewhere);
		// An offer not yet answered, on a visit that starts before the lapse (its expiry left alone).
		UUID offeredBefore = visit(otherHousehold, VISIT_DAY.minusDays(1), LocalTime.of(16, 0));
		UUID pendingOffer = offer(lapsing, offeredBefore).id();
		claimAll(pendingOffer);
		eligibilityChanged(lapsing);
		Timer lapse = timer(lapsing, "support.clearance-lapse");
		assertThat(lapse.dueAt()).isEqualTo(lapsesAt);
		assertThat(lapse.idempotencyKey()).isEqualTo("support.clearance-lapse:" + lapsing + ":2033-05-04");

		claim(lapse);
		this.clock.fixAt(lapsesAt.plus(Duration.ofMinutes(1)));
		fire(lapse);
		awaitListeners(List.of(lapsing));

		for (UUID released : List.of(releasedAssignment, elsewhereAssignment)) {
			AssignmentView view = inMarket(() -> this.assignments.get(released));
			assertThat(view.status()).isEqualTo(AssignmentStatus.RELEASED);
			assertThat(view.ended().reason()).isEqualTo(AssignmentEndReason.SAFEGUARDING_REVOKED);
		}
		assertThat(status(keptAssignment)).as("the visit before the lapse date keeps its provider")
			.isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(status(pendingOffer).pending()).as("and so does the offer of a visit before the lapse")
			.isTrue();
		assertThat(inMarket(() -> this.agreements.occurrence(onTheDay)).status().isOpen())
			.as("the visit stays open, nothing is cancelled")
			.isTrue();
	}

	@Test
	void aCheckRenewedBeforeItLapsesReleasesNothingAndGetsATimerOnTheNewDate() {
		UUID renewing = cleared("Renewing", Instant.parse("2032-05-04T06:00:00Z"));
		UUID renewingAccount = link(renewing);
		UUID onTheDay = visit(this.household, VISIT_DAY);
		this.safeguarding.approved(renewing, agreementOf(onTheDay), RECORDER, OFFICER);
		UUID keptAssignment = accept(renewing, renewingAccount, onTheDay);
		eligibilityChanged(renewing);
		Timer lapse = timer(renewing, "support.clearance-lapse");
		assertThat(lapse.idempotencyKey()).isEqualTo("support.clearance-lapse:" + renewing + ":2033-05-04");

		// Renewed on 2 May 2033: the checks now lapse on 2 May 2034.
		this.jdbc.sql("UPDATE provider_stage_records SET recorded_at = :now WHERE provider_id = :id")
			.param("now", Timestamp.from(NOW))
			.param("id", renewing)
			.update();
		eligibilityChanged(renewing);
		assertThat(lapseTimers(renewing)).extracting(Timer::idempotencyKey)
			.contains("support.clearance-lapse:" + renewing + ":2034-05-02");
		claim(lapse);
		this.clock.fixAt(lapse.dueAt().plus(Duration.ofMinutes(1)));
		fire(lapse);

		assertThat(published("SafeguardingClearanceLapsed", renewing)).as("assignment is not told").isZero();
		assertThat(status(keptAssignment)).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void theDailySweepSchedulesTheTimersOfChecksThatHaveNone() {
		// Checks recorded before the timers existed: no event has scheduled theirs.
		UUID swept = cleared("Swept", Instant.parse("2032-05-04T06:00:00Z"));
		assertThat(lapseTimers(swept)).isEmpty();
		Timer firstPage = new Timer(UuidV7.next(), TimerTarget.of("support.clearance-lapse-sweep", ETHIOPIA),
				"support.clearance-lapse-sweep", ETHIOPIA, Map.of("lapseDay", "2033-05-02"), "test-sweep-" + UuidV7.next(),
				NOW, TimerStatus.FIRED, 1, NOW, null, NOW, NOW, null);

		try {
			fire(firstPage);

			// Later pages, if the market has more providers than one page, run on the scheduler.
			long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
			while (lapseTimers(swept).isEmpty() && System.nanoTime() < deadline) {
				pause();
			}
			assertThat(lapseTimers(swept)).extracting(Timer::idempotencyKey)
				.containsExactly("support.clearance-lapse:" + swept + ":2033-05-04");
		}
		finally {
			this.jdbc.sql("""
					delete from shared_timer where target_type = 'support.clearance-lapse-sweep'
					and idempotency_key like 'support.clearance-lapse-sweep:2033-%'""").update();
		}
	}

	@Test
	void theProviderIsRemindedOnce30DaysBeforeACheckLapses() {
		// Checks recorded on 11 June 2032 lapse on 11 June 2033; the reminder is due on 12 May 2033.
		UUID lapsing = cleared("Reminded", Instant.parse("2032-06-11T06:00:00Z"));
		eligibilityChanged(lapsing);
		eligibilityChanged(lapsing);
		List<Timer> reminders = inMarket(() -> this.timers.findByTarget(TimerTarget.of("support.provider-clearance",
				lapsing)))
			.stream()
			.filter(timer -> timer.action().equals("support.clearance-lapse-reminder"))
			.toList();
		assertThat(reminders).as("one reminder timer, however often the checks change").hasSize(1);
		Timer reminder = reminders.getFirst();
		assertThat(reminder.dueAt()).isEqualTo(Instant.parse("2033-05-11T21:00:00Z"));

		claim(reminder);
		this.clock.fixAt(reminder.dueAt().plus(Duration.ofMinutes(1)));
		fire(reminder);
		fire(reminder);

		assertThat(reminders(lapsing)).as("sent once, even when the timer runs again").isEqualTo(1);
	}

	// Helpers

	/** An eligible cleaner with the enhanced tier's checks recorded at {@code checked}, and the training. */
	private UUID cleared(String firstName, Instant checked) {
		UUID id = this.data.cleaner(firstName, 0, NOW);
		this.safeguarding.trackProvider(id);
		this.data.providers.passEnhancedChecks(List.of(id), checked);
		this.safeguarding.completeTraining(id, NOW);
		return id;
	}

	private UUID visit(UUID householdId, LocalDate day) {
		return visit(householdId, day, LocalTime.of(10, 0));
	}

	private UUID visit(UUID householdId, LocalDate day, LocalTime start) {
		return this.data.occurrence(this.care, householdId, day, start, Duration.ofHours(2), true, "Example", null);
	}

	private UUID agreementOf(UUID occurrenceId) {
		return inMarket(() -> this.agreements.occurrence(occurrenceId)).agreementId();
	}

	private UUID accept(UUID occurrenceId) {
		return accept(this.provider, this.account, occurrenceId);
	}

	/** Offers the visit to the provider, who accepts it. */
	private UUID accept(UUID providerId, UUID accountId, UUID occurrenceId) {
		AssignmentView offered = offer(providerId, occurrenceId);
		inMarket(() -> this.jobs.accept(accountId, offered.id(), null, "test-key-" + UuidV7.next(),
				"/api/v1/provider/job-offers/test/acceptance"));
		return offered.id();
	}

	private AssignmentView offer(UUID occurrenceId) {
		return offer(this.provider, occurrenceId);
	}

	private AssignmentView offer(UUID providerId, UUID occurrenceId) {
		long lockVersion = inMarket(() -> this.staffing.get(occurrenceId)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(occurrenceId, lockVersion, occurrenceId,
				providerId, AssignmentMode.OFFER, null, null, false, null), UuidV7.next(), "test-key-" + UuidV7.next(),
				"/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	private void assertRefused(UUID occurrenceId, String code) {
		assertThatExceptionOfType(InvalidAssignmentInputException.class).isThrownBy(() -> offer(occurrenceId))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidAssignmentInputException.InputError::code)
				.contains("provider_not_assignable", code));
	}

	private boolean cleared(UUID householdId) {
		return inMarket(() -> this.transactions.execute(status -> this.gate.cleared(this.care,
				"enhanced-safeguarding", householdId, false, this.provider)));
	}

	private AssignmentStatus status(UUID assignmentId) {
		return inMarket(() -> this.assignments.get(assignmentId)).status();
	}

	private List<StaffingAttention> slotAttention(UUID occurrenceId) {
		return inMarket(() -> this.staffing.get(occurrenceId)).slots()
			.stream()
			.flatMap(slot -> slot.attention().stream())
			.toList();
	}

	private List<FirstVisitReviewView> reviewsOf(UUID providerId) {
		return inMarket(() -> this.reviews.list(providerId, null, List.of(), false, null, 100)).items();
	}

	private FirstVisitReviewView reviewOf(UUID assignmentId) {
		return reviewsOf(this.provider).stream()
			.filter(review -> review.assignmentId().equals(assignmentId))
			.findFirst()
			.orElseThrow(() -> new AssertionError("no review of " + assignmentId));
	}

	/** The recorder made the supervisor visit an hour after the visit began, and records it now. */
	private FirstVisitReviewView recordFinding(FirstVisitReviewView review, FirstVisitReviewResult result) {
		return inMarket(() -> this.reviews.recordFinding(RECORDER, review.id(), review.lockVersion(),
				new FirstVisitReviewView.FindingInput(FirstVisitReviewMethod.SUPERVISOR_VISIT, result,
						review.visitStartsAt().plus(Duration.ofHours(1)), UUID.fromString(RECORDER.id()), null)));
	}

	private FirstVisitReviewView decide(Actor actor, FirstVisitReviewView review, FirstVisitReviewDecision decision) {
		return inMarket(() -> this.reviews.decide(actor, review.id(), review.lockVersion(), decision, null));
	}

	/** The review's timer whose idempotency key is {@code keyPrefix} and the review's ID. */
	private Timer reviewTimer(FirstVisitReviewView review, String keyPrefix) {
		return inMarket(() -> this.timers.findByTarget(TimerTarget.of("support.first-visit-review", review.id())))
			.stream()
			.filter(timer -> (keyPrefix + review.id()).equals(timer.idempotencyKey()))
			.findFirst()
			.orElseThrow(() -> new AssertionError("no timer " + keyPrefix + review.id()));
	}

	private List<Timer> lapseTimers(UUID providerId) {
		return inMarket(() -> this.timers.findByTarget(TimerTarget.of("support.provider-clearance", providerId)))
			.stream()
			.filter(timer -> timer.action().equals("support.clearance-lapse"))
			.toList();
	}

	/** Claims every timer of the assignment (its offer's expiry), so the scheduler leaves them alone. */
	private void claimAll(UUID assignmentId) {
		inMarket(() -> this.timers.findByTarget(TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId)))
			.forEach(this::claim);
	}

	/** The event publications of the type (simple name) naming the ID. */
	private long published(String eventType, UUID id) {
		return this.jdbc.sql("""
				select count(*) from event_publication
				where event_type like :type and serialized_event like :id""")
			.param("type", "%." + eventType)
			.param("id", "%" + id + "%")
			.query(Long.class)
			.single();
	}

	private static void pause() {
		try {
			Thread.sleep(200);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	/** The provider module's event after a stage outcome is recorded. */
	private void eligibilityChanged(UUID providerId) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.events
			.publishEvent(new ProviderEligibilityChanged(UuidV7.next(), ETHIOPIA, providerId))));
		awaitListeners(List.of(providerId));
	}

	private Timer timer(UUID providerId, String action) {
		return inMarket(() -> this.timers.findByTarget(TimerTarget.of("support.provider-clearance", providerId)))
			.stream()
			.filter(timer -> timer.action().equals(action))
			.findFirst()
			.orElseThrow(() -> new AssertionError("no timer " + action + " for " + providerId));
	}

	/**
	 * Marks the timer FIRED, as the scheduler does when it claims it, so the running scheduler leaves
	 * it to {@link #fire}.
	 */
	private void claim(Timer timer) {
		this.jdbc.sql("UPDATE shared_timer SET status = 'FIRED', fired_at = due_at WHERE id = :id")
			.param("id", timer.id())
			.update();
	}

	/** Runs the timer's handler as the scheduler would: in its market, in a transaction. */
	private void fire(Timer timer) {
		TimerHandler handler = this.handlers.stream()
			.filter(candidate -> candidate.action().equals(timer.action()))
			.findFirst()
			.orElseThrow();
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> handler.handle(timer)));
	}

	private long reminders(UUID providerId) {
		return this.jdbc.sql("""
				select count(*) from notifications
				where notification_type = :type and recipient_type = 'PROVIDER' and recipient_id = :provider""")
			.param("type", SafeguardingTestData.LAPSE_REMINDER_TYPE)
			.param("provider", providerId)
			.query(Long.class)
			.single();
	}

	private void awaitListeners(List<UUID> recordIds) {
		ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30), () -> recordIds, () -> true);
	}

	/** Links the provider record to a fresh fake account ID, as the provider's sign-in would. */
	private UUID link(UUID providerId) {
		UUID accountId = UuidV7.next();
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", accountId)
			.param("id", providerId)
			.update();
		return accountId;
	}

	private static <T> T inMarket(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

}
