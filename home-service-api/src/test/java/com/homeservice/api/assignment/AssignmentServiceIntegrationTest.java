package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.assignment.InvalidAssignmentInputException.InputError;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Staff's assignments against the real database, scheduling's agreements and occurrences and the
 * ledger's pay rules (Plan P1.C1b; assignment.yaml STATUS DOMAINS, JOB OFFERS, PAY SHOWN UP FRONT,
 * OVERRIDES AND MAKER-CHECKER, CONCURRENCY): the three modes, the offer and its window, the
 * provider's answer recorded by staff, withdrawal and release, the three timers, the guards on the
 * slot, the occurrence, the agreement and the provider, the staffing record's version and slots,
 * and the Idempotency-Key of a create.
 */
@IntegrationTest
class AssignmentServiceIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: outside the illustrative quiet hours (21:00 to 07:00). */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Tuesday 3 May 2033. The visit is 10:00 to 12:00 in Addis Ababa (07:00 to 09:00 UTC). */
	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final String PATH = "/api/v1/admin/occurrence-staffing/test/assignments";

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	StaffingService staffing;

	@Autowired
	ProviderHolds holds;

	@Autowired
	Timers timers;

	@Autowired
	AuditLog audit;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AssignmentQueries queries;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	UUID staff;

	UUID provider;

	UUID occurrence;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = UuidV7.next();
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.occurrence = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- The three modes ----

	@Test
	void anOfferIsSentWithItsWindowItsHoldAndThePayShown() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);

		assertThat(offered.status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(offered.windowOpensAt()).isEqualTo(NOW);
		assertThat(offered.respondBy()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
		assertThat(offered.hold()).isNotNull();
		assertThat(offered.hold().status()).isEqualTo(ProviderHoldStatus.ACTIVE);
		assertThat(offered.hold().expiresAt()).isEqualTo(offered.respondBy());
		assertThat(offered.hold().ownerId()).isEqualTo(offered.id());
		// ILLUSTRATIVE pay book: 2 hours at the level-2 rate of 80.00 and a transport allowance of 40.00.
		assertThat(offered.pay().total()).isEqualTo(Money.of("200.00", "ETB"));
		assertThat(offered.pay().lines()).extracting(AssignmentView.PayLine::type)
			.containsExactly("HOURLY_RATE", "ALLOWANCE");
		assertThat(offered.pay().payBookRef()).startsWith("ledger.pay-book/standard/");
		assertThat(offered.override()).isNull();
		assertThat(offered.history()).extracting(AssignmentView.HistoryEntry::to)
			.containsExactly(AssignmentStatus.CANDIDATE_IDENTIFIED, AssignmentStatus.AWAITING_RESPONSE);
		assertThat(timer(offered.id(), AssignmentService.RESPONSE_ACTION).dueAt()).isEqualTo(offered.respondBy());

		StaffingView record = staffing();
		assertThat(record.lockVersion()).isEqualTo(1);
		assertThat(record.slots()).singleElement().satisfies(slot -> {
			assertThat(slot.status()).isEqualTo(StaffingSlotStatus.PENDING);
			assertThat(slot.pending().assignmentId()).isEqualTo(offered.id());
		});
		List<AuditEntry> entries = MarketScope.call(ETHIOPIA,
				() -> this.audit.entriesFor(ETHIOPIA, AssignmentLifecycle.RECORD_TYPE, offered.id().toString()));
		assertThat(entries).singleElement().satisfies(entry -> assertThat(entry.action()).isEqualTo("assignment.create"));
	}

	@Test
	void insideTheQuietHoursTheOfferWaitsAndItsWindowOpensAtTheirEnd() {
		Instant evening = Instant.parse("2033-05-02T19:00:00Z"); // 22:00 in Addis Ababa
		this.clock.fixAt(evening);

		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);

		assertThat(offered.status()).isEqualTo(AssignmentStatus.OFFERED);
		Instant opens = Instant.parse("2033-05-03T04:00:00Z"); // 07:00 in Addis Ababa
		assertThat(offered.windowOpensAt()).isEqualTo(opens);
		assertThat(offered.respondBy()).isEqualTo(opens.plus(Duration.ofMinutes(30)));
		assertThat(timer(offered.id(), AssignmentService.WINDOW_OPEN_ACTION).dueAt()).isEqualTo(opens);

		this.clock.fixAt(opens);
		MarketScope.run(ETHIOPIA, () -> this.assignments.windowOpenDue(offered.id()));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
	}

	@Test
	void theWindowClosesAtTheCutOffAndTooLateAnOfferIsRefused() {
		UUID soon = this.data.occurrence(LocalDate.of(2033, 5, 2), LocalTime.of(12, 0), Duration.ofHours(2));
		// 12:00 local is 09:00 UTC: the illustrative cut-off of 2 hours closes the window at 07:00 UTC.
		AssignmentView offered = create(soon, 0, AssignmentMode.OFFER, this.provider, null, null);
		assertThat(offered.respondBy()).isEqualTo(Instant.parse("2033-05-02T06:30:00Z"));

		UUID tooSoon = this.data.occurrence(LocalDate.of(2033, 5, 2), LocalTime.of(11, 0), Duration.ofHours(1));
		UUID other = this.data.cleaner("Other", 300, NOW);
		assertThat(invalid(() -> create(tooSoon, 0, AssignmentMode.OFFER, other, null, null)))
			.containsExactly(new InputError("/mode", "too_late_to_offer"));
	}

	@Test
	void aCandidateHoldsTheProvidersTimeAndItsOfferExtendsTheHold() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);

		assertThat(candidate.status()).isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);
		assertThat(candidate.respondBy()).isNull();
		// The test profile's candidate hold (45 minutes) differs from its response window (30 minutes).
		assertThat(candidate.hold().expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(45)));
		assertThat(timer(candidate.id(), AssignmentService.CANDIDATE_HOLD_ACTION).status())
			.isEqualTo(TimerStatus.SCHEDULED);

		this.clock.fixAt(NOW.plus(Duration.ofMinutes(10)));
		AssignmentView offered = MarketScope.call(ETHIOPIA,
				() -> this.assignments.offer(candidate.id(), candidate.lockVersion(), true, this.staff));

		assertThat(offered.status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(offered.smsRequested()).isTrue();
		assertThat(offered.respondBy()).isEqualTo(NOW.plus(Duration.ofMinutes(40)));
		assertThat(offered.hold().expiresAt()).isEqualTo(offered.respondBy());
		assertThat(timer(candidate.id(), AssignmentService.CANDIDATE_HOLD_ACTION).status())
			.isEqualTo(TimerStatus.CANCELLED);
		assertThat(offered.lockVersion()).isEqualTo(1);
		List<AuditEntry> entries = MarketScope.call(ETHIOPIA,
				() -> this.audit.entriesFor(ETHIOPIA, AssignmentLifecycle.RECORD_TYPE, candidate.id().toString()));
		assertThat(entries).extracting(AuditEntry::action).containsExactly("assignment.create", "assignment.offer");
		assertThat(entries.getLast().actor().id()).isEqualTo(this.staff.toString());
		assertThat(entries.getLast().details()).contains("\"status\":\"AWAITING_RESPONSE\"")
			.contains("\"providerId\":\"" + this.provider + "\"");
	}

	@Test
	void aCandidateWhoseHoldEndedLapsesAndItsOfferIsRefused() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);
		stopTimers(candidate.id());
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(46)));

		assertThatExceptionOfType(AssignmentStateConflictException.class).isThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.assignments.offer(candidate.id(), candidate.lockVersion(), false, this.staff)));

		AssignmentView lapsed = get(candidate.id());
		assertThat(lapsed.status()).isEqualTo(AssignmentStatus.EXPIRED);
		assertThat(lapsed.ended().reason()).isEqualTo(AssignmentEndReason.CANDIDATE_HOLD_LAPSED);
		assertThat(lapsed.hold().status()).isEqualTo(ProviderHoldStatus.EXPIRED);
		assertThat(staffing().slots()).singleElement().satisfies(slot -> {
			assertThat(slot.status()).isEqualTo(StaffingSlotStatus.OPEN);
			assertThat(slot.attention()).containsExactly(StaffingAttention.LAST_OFFER_EXPIRED);
		});
	}

	@Test
	void theCandidateHoldTimerLapsesACandidate() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);
		assertThat(timer(candidate.id(), AssignmentService.CANDIDATE_HOLD_ACTION).dueAt())
			.isEqualTo(NOW.plus(Duration.ofMinutes(45)));
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(44)));
		MarketScope.run(ETHIOPIA, () -> this.assignments.candidateHoldDue(candidate.id()));
		assertThat(get(candidate.id()).status()).as("before the hold ends")
			.isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);

		this.clock.fixAt(NOW.plus(Duration.ofMinutes(45)));
		MarketScope.run(ETHIOPIA, () -> this.assignments.candidateHoldDue(candidate.id()));

		assertThat(get(candidate.id()).status()).isEqualTo(AssignmentStatus.EXPIRED);
	}

	@Test
	void theResponseTimerExpiresAnOfferWithoutAnAnswerAndReleasesItsTime() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(29)));
		MarketScope.run(ETHIOPIA, () -> this.assignments.responseDue(offered.id()));
		assertThat(get(offered.id()).status()).as("before respondBy").isEqualTo(AssignmentStatus.AWAITING_RESPONSE);

		this.clock.fixAt(NOW.plus(Duration.ofMinutes(30)));
		MarketScope.run(ETHIOPIA, () -> this.assignments.responseDue(offered.id()));

		AssignmentView expired = get(offered.id());
		assertThat(expired.status()).isEqualTo(AssignmentStatus.EXPIRED);
		assertThat(expired.ended().reason()).isEqualTo(AssignmentEndReason.RESPONSE_WINDOW_PASSED);
		assertThat(expired.hold().status()).isNotEqualTo(ProviderHoldStatus.ACTIVE);
	}

	@Test
	void anAcceptanceRecordedAtCreationCommitsTheProvidersTimeAndLocksTheOccurrence() {
		AssignmentView accepted = create(AssignmentMode.RECORD_ACCEPTANCE, this.provider, null,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW.minus(Duration.ofMinutes(5))));

		assertThat(accepted.status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(accepted.hold().status()).isEqualTo(ProviderHoldStatus.CONVERTED);
		assertThat(accepted.response().channel()).isEqualTo(ResponseChannel.PHONE);
		assertThat(accepted.response().recordedBy()).isEqualTo(this.staff);
		assertThat(commitments(accepted.id())).isEqualTo(1);
		assertThat(this.data.assignedLock(this.occurrence)).isTrue();
		assertThat(staffing().slots().getFirst().status()).isEqualTo(StaffingSlotStatus.FILLED);
	}

	@Test
	void anAnswerFromTheFutureIsRefused() {
		assertThat(invalid(() -> create(AssignmentMode.RECORD_ACCEPTANCE, this.provider, null,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW.plusSeconds(1)))))
			.containsExactly(new InputError("/response/respondedAt", "in_future"));
	}

	// ---- Answers, withdrawal and release ----

	@Test
	void anAcceptanceRecordedByStaffAndAReleaseOpenTheSlotAgain() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		AssignmentView accepted = MarketScope.call(ETHIOPIA,
				() -> this.assignments.recordResponse(offered.id(), new AssignmentAnswer(offered.lockVersion(),
						RecordedResponse.ACCEPTED, ResponseChannel.SMS, NOW, null, "Example note"), this.staff));
		assertThat(accepted.status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(accepted.note()).isEqualTo("Example note");
		assertThat(timer(offered.id(), AssignmentService.RESPONSE_ACTION).status()).isEqualTo(TimerStatus.CANCELLED);
		assertThat(this.data.assignedLock(this.occurrence)).isTrue();

		AssignmentView released = MarketScope.call(ETHIOPIA, () -> this.assignments.release(accepted.id(),
				new AssignmentEnding(accepted.lockVersion(), StaffEndReasonCode.PROVIDER_CANNOT_ATTEND, null),
				this.staff));

		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.RELEASED_BY_STAFF);
		assertThat(released.ended().staffReasonCode()).isEqualTo(StaffEndReasonCode.PROVIDER_CANNOT_ATTEND);
		assertThat(released.ended().endedBy()).isEqualTo(this.staff);
		assertThat(activeCommitments(accepted.id())).isZero();
		assertThat(this.data.assignedLock(this.occurrence)).isFalse();
		assertThat(staffing().slots().getFirst().status()).isEqualTo(StaffingSlotStatus.OPEN);
		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.release(accepted.id(),
					new AssignmentEnding(released.lockVersion(), StaffEndReasonCode.OTHER, "Example"), this.staff)));
	}

	@Test
	void theLeadOfAVisitThatHasBegunIsNotReleased() {
		AssignmentView accepted = create(AssignmentMode.RECORD_ACCEPTANCE, this.provider, null,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));
		this.data.occurrenceStatus(this.occurrence,
				com.homeservice.api.scheduling.agreement.OccurrenceStatus.ARRIVED);

		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.release(accepted.id(),
					new AssignmentEnding(accepted.lockVersion(), StaffEndReasonCode.STAFFING_CHANGED, null),
					this.staff)));
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void aDeclineEndsTheOfferAndTheProviderThenNeedsAnOverride() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		AssignmentView declined = MarketScope.call(ETHIOPIA,
				() -> this.assignments.recordResponse(offered.id(), new AssignmentAnswer(offered.lockVersion(),
						RecordedResponse.DECLINED, ResponseChannel.PHONE, NOW, JobDeclineReasonCode.TOO_FAR, null),
						this.staff));
		assertThat(declined.status()).isEqualTo(AssignmentStatus.DECLINED);
		assertThat(declined.response().declineReasonCode()).isEqualTo(JobDeclineReasonCode.TOO_FAR);
		assertThat(declined.hold().status()).isEqualTo(ProviderHoldStatus.RELEASED);
		assertThat(staffing().slots().getFirst().attention()).containsExactly(StaffingAttention.LAST_OFFER_DECLINED);

		long lockVersion = staffing().lockVersion();
		assertThat(invalid(() -> create(this.occurrence, lockVersion, AssignmentMode.OFFER, this.provider, null, null)))
			.containsExactly(new InputError("/override", "override_reason_required"));
		AssignmentView again = create(this.occurrence, lockVersion, AssignmentMode.OFFER, this.provider,
				new NewAssignment.OverrideInput(OverrideReasonCode.PROVIDER_AGREED_OUTSIDE_PATTERN, null), null);
		assertThat(again.override().flags()).containsExactly(CandidateFlagCode.RESPONDED_BEFORE);
		assertThat(again.override().requestedBy()).isEqualTo(this.staff);
	}

	@Test
	void noResponseExpiresAnOpenOfferAndAWithdrawalCancelsACandidate() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		AssignmentView expired = MarketScope.call(ETHIOPIA, () -> this.assignments.recordResponse(offered.id(),
				new AssignmentAnswer(offered.lockVersion(), RecordedResponse.NO_RESPONSE, ResponseChannel.PHONE, NOW,
						null, null),
				this.staff));
		assertThat(expired.status()).isEqualTo(AssignmentStatus.EXPIRED);
		assertThat(expired.ended().reason()).isEqualTo(AssignmentEndReason.NO_RESPONSE_RECORDED);

		UUID other = this.data.cleaner("Other", 200, NOW);
		AssignmentView candidate = create(this.occurrence, staffing().lockVersion(), AssignmentMode.IDENTIFY_CANDIDATE,
				other, new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null), null);
		AssignmentView cancelled = MarketScope.call(ETHIOPIA, () -> this.assignments.cancel(candidate.id(),
				new AssignmentEnding(candidate.lockVersion(), StaffEndReasonCode.CHOSE_ANOTHER_PROVIDER, null),
				this.staff));
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.WITHDRAWN_BY_STAFF);
		assertThat(cancelled.hold().status()).isEqualTo(ProviderHoldStatus.RELEASED);
		assertThat(timer(candidate.id(), AssignmentService.CANDIDATE_HOLD_ACTION).status())
			.isEqualTo(TimerStatus.CANCELLED);
	}

	// ---- Guards ----

	@Test
	void aStaleLockVersionAndASlotThatIsNotOpenAreRefused() {
		assertThatExceptionOfType(OptimisticLockingFailureException.class)
			.isThrownBy(() -> create(this.occurrence, 3, AssignmentMode.OFFER, this.provider, null, null));
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		UUID other = this.data.cleaner("Other", 200, NOW);
		assertThatExceptionOfType(OptimisticLockingFailureException.class).as("the record moved on to version 1")
			.isThrownBy(() -> create(this.occurrence, 0, AssignmentMode.OFFER, other, null, null));

		assertThatExceptionOfType(AssignmentStateConflictException.class).isThrownBy(() -> create(this.occurrence,
				staffing().lockVersion(), AssignmentMode.OFFER, other, null, null));
		assertThatExceptionOfType(OptimisticLockingFailureException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.cancel(offered.id(),
					new AssignmentEnding(offered.lockVersion() + 1, StaffEndReasonCode.ENTERED_IN_ERROR, null),
					this.staff)));
	}

	@Test
	void aLaterStepRefusesAFlagTheOverrideDidNotCover() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);
		this.jdbc.sql("DELETE FROM provider_zones WHERE provider_id = :id").param("id", this.provider).update();

		assertThat(invalid(() -> MarketScope.call(ETHIOPIA,
				() -> this.assignments.offer(candidate.id(), candidate.lockVersion(), false, this.staff))))
			.containsExactly(new InputError("/override", "override_not_covering"));
		assertThat(get(candidate.id()).status()).isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);
	}

	@Test
	void anAgreementThatIsNotActiveIsRefused() {
		UUID unpaid = this.data.occurrence(VISIT_DAY, LocalTime.of(14, 0), Duration.ofHours(2), false);

		assertThat(invalid(() -> create(unpaid, 0, AssignmentMode.OFFER, this.provider, null, null)))
			.containsExactly(new InputError("", "agreement_not_active"));
		assertThat(staffing(unpaid).slots().getFirst().attention()).containsExactly(StaffingAttention.AGREEMENT_NOT_ACTIVE);
	}

	@Test
	void aProviderWithABlockerIsRefusedWithEveryBlocker() {
		UUID busy = this.data.cleaner("Busy", 100, NOW);
		UUID offer = this.data.providers.offer();
		MarketScope.run(ETHIOPIA, () -> this.holds.placeForOffer(offer, 1, busy, STARTS.plus(Duration.ofHours(1)),
				STARTS.plus(Duration.ofHours(3)), NOW.plus(Duration.ofHours(1))));

		assertThat(invalid(() -> create(AssignmentMode.OFFER, busy, null, null))).containsExactly(
				new InputError("/providerId", "provider_not_assignable"), new InputError("/providerId", "time_conflict"));
		assertThat(staffing().lockVersion()).as("nothing was stored").isZero();
	}

	@Test
	void anAcceptanceAfterTheHoldEndedLapsesTheAssignmentAndIsRefused() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);
		AssignmentView offered = create(this.data.occurrence(VISIT_DAY, LocalTime.of(14, 0), Duration.ofHours(2)), 0,
				AssignmentMode.OFFER, this.data.cleaner("Other", 200, NOW),
				new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null), null);
		// Past the offer's respondBy (30 minutes) but not the candidate hold (45 minutes): a staff-recorded
		// acceptance is not refused for the window, only for the hold, which ended with it.
		stopTimers(offered.id());
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(31)));
		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> accept(offered.id(), offered.lockVersion(), NOW.plus(Duration.ofMinutes(20))));
		AssignmentView expired = get(offered.id());
		assertThat(expired.status()).isEqualTo(AssignmentStatus.EXPIRED);
		assertThat(expired.ended().reason()).isEqualTo(AssignmentEndReason.RESPONSE_WINDOW_PASSED);
		assertThat(commitments(offered.id())).isZero();
		assertThat(accept(candidate.id(), candidate.lockVersion(), NOW).status()).as("its hold is still active")
			.isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void anAnswerFromBeforeTheOfferIsRefused() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(5)));

		assertThat(invalid(() -> accept(offered.id(), offered.lockVersion(), NOW.minusSeconds(1))))
			.containsExactly(new InputError("/respondedAt", "before_offer"));
		assertThat(invalid(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.recordResponse(offered.id(),
				new AssignmentAnswer(offered.lockVersion(), RecordedResponse.DECLINED, ResponseChannel.PHONE,
						NOW.minusSeconds(1), null, null),
				this.staff))))
			.containsExactly(new InputError("/respondedAt", "before_offer"));
		assertThat(accept(offered.id(), offered.lockVersion(), NOW).status()).as("at the offer")
			.isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void aReleaseKeepsTheOccurrencesAssignedLockWhileAnotherProviderIsAccepted() {
		UUID helper = helperSlots(1).getFirst();
		UUID other = this.data.cleaner("Other", 200, NOW);
		AssignmentView lead = create(AssignmentMode.RECORD_ACCEPTANCE, this.provider, null,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));
		AssignmentView second = createIn(helper, AssignmentMode.RECORD_ACCEPTANCE, other,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));

		release(second);
		assertThat(this.data.assignedLock(this.occurrence)).as("the LEAD is still ACCEPTED").isTrue();
		release(lead);
		assertThat(this.data.assignedLock(this.occurrence)).isFalse();
	}

	@Test
	void aHelperIsAssignedToAVisitInProgressOnlyBeforeItsEnd() {
		List<UUID> helpers = helperSlots(2);
		this.data.occurrenceStatus(this.occurrence, com.homeservice.api.scheduling.agreement.OccurrenceStatus.IN_PROGRESS);
		Instant ends = STARTS.plus(Duration.ofHours(2));
		this.clock.fixAt(ends.minusSeconds(60));
		assertThat(createIn(helpers.get(0), AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null).status())
			.isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);

		this.clock.fixAt(ends);
		UUID other = this.data.cleaner("Other", 200, ends);
		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> createIn(helpers.get(1), AssignmentMode.IDENTIFY_CANDIDATE, other, null));
	}

	@Test
	void aProviderAlreadyOnTheOccurrenceIsRefusedForItsOtherSlots() {
		UUID helper = helperSlots(1).getFirst();
		create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);

		assertThat(invalid(() -> createIn(helper, AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null)))
			.contains(new InputError("/providerId", "provider_not_assignable"),
					new InputError("/providerId", "already_on_occurrence"));
	}

	@Test
	void anotherMarketSeesNoneOfTheAssignments() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null, null);
		UUID uganda = AssignmentTestData.UGANDA;

		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(uganda, () -> this.assignments.get(offered.id())));
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(uganda, () -> this.assignments.cancel(offered.id(),
					new AssignmentEnding(offered.lockVersion(), StaffEndReasonCode.ENTERED_IN_ERROR, null), this.staff)));
		assertThat(MarketScope.call(uganda, () -> this.queries.find(offered.id()))).isEmpty();
		assertThat(MarketScope.call(uganda, () -> this.queries.forOccurrence(this.occurrence))).isEmpty();
		Optional<AssignmentQueries.AssignmentRow> locked = MarketScope.call(uganda,
				() -> this.transactions.execute(status -> this.queries.lock(offered.id())));
		assertThat(locked).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.find(offered.id()))).isPresent();
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
	}

	// ---- Idempotency ----

	@Test
	void aRetryWithTheSameKeyAnswersTheSameAssignmentAndAnotherBodyIsRefused() {
		NewAssignment input = input(this.occurrence, 0, AssignmentMode.OFFER, this.provider, null, null);
		String key = "test-key-" + UuidV7.next();
		AssignmentView first = MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH));
		AssignmentView again = MarketScope.call(ETHIOPIA, () -> this.assignments.create(input, this.staff, key, PATH));
		assertThat(again.id()).isEqualTo(first.id());

		NewAssignment other = input(this.occurrence, 0, AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null, null);
		assertThatExceptionOfType(IdempotencyKeyReusedException.class)
			.isThrownBy(() -> MarketScope.call(ETHIOPIA, () -> this.assignments.create(other, this.staff, key, PATH)));
	}

	// ---- Slots ----

	@Test
	void slotsAreReplacedWithOneLeadAndASlotInUseIsKept() {
		StaffingView initial = staffing();
		assertThat(initial.lockVersion()).isZero();
		assertThat(initial.slots()).singleElement().satisfies(slot -> {
			assertThat(slot.slotId()).isEqualTo(this.occurrence);
			assertThat(slot.role()).isEqualTo(AssignmentRole.LEAD);
		});

		StaffingView team = replace(0, new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, "cleaner"),
				new StaffingSlotsChange.Slot(null, AssignmentRole.HELPER, null));
		assertThat(team.lockVersion()).isEqualTo(1);
		assertThat(team.slots()).extracting(StaffingView.Slot::role)
			.containsExactly(AssignmentRole.LEAD, AssignmentRole.HELPER);
		assertThat(team.slots().getFirst().skillCode()).isEqualTo("cleaner");

		assertThat(invalid(() -> replace(1, new StaffingSlotsChange.Slot(null, AssignmentRole.HELPER, null))))
			.containsExactly(new InputError("/slots", "one_lead_required"));
		assertThat(invalid(() -> replace(1, new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, "no-such-skill"))))
			.containsExactly(new InputError("/slots/0/skillCode", "unknown_skill"));
		assertThatExceptionOfType(OptimisticLockingFailureException.class)
			.isThrownBy(() -> replace(0, new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, null)));

		UUID helper = team.slots().get(1).slotId();
		AssignmentView offered = MarketScope.call(ETHIOPIA, () -> this.assignments.create(
				new NewAssignment(this.occurrence, 1, helper, this.provider, AssignmentMode.OFFER, null, null, false, null),
				this.staff, "test-key-" + UuidV7.next(), PATH));
		assertThat(offered.role()).isEqualTo(AssignmentRole.HELPER);
		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> replace(2, new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, "cleaner")));
	}

	// ---- Helpers ----

	/** Adds {@code count} HELPER slots to the occurrence's LEAD, and returns their IDs. */
	private List<UUID> helperSlots(int count) {
		List<StaffingSlotsChange.Slot> slots = new java.util.ArrayList<>();
		slots.add(new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, null));
		for (int index = 0; index < count; index++) {
			slots.add(new StaffingSlotsChange.Slot(null, AssignmentRole.HELPER, null));
		}
		StaffingView team = replace(staffing().lockVersion(), slots.toArray(StaffingSlotsChange.Slot[]::new));
		return team.slots().stream().filter(slot -> slot.role() == AssignmentRole.HELPER)
			.map(StaffingView.Slot::slotId).toList();
	}

	/** A create for a slot of the occurrence, with an override in case the provider needs one. */
	private AssignmentView createIn(UUID slotId, AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable RecordedAcceptance response) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.create(new NewAssignment(this.occurrence,
				staffing().lockVersion(), slotId, providerId, mode,
				new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null), null, false, response),
				this.staff, "test-key-" + UuidV7.next(), PATH));
	}

	private AssignmentView accept(UUID assignmentId, long lockVersion, Instant respondedAt) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.recordResponse(assignmentId,
				new AssignmentAnswer(lockVersion, RecordedResponse.ACCEPTED, ResponseChannel.PHONE, respondedAt, null,
						null),
				this.staff));
	}

	private AssignmentView release(AssignmentView accepted) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.release(accepted.id(),
				new AssignmentEnding(accepted.lockVersion(), StaffEndReasonCode.STAFFING_CHANGED, null), this.staff));
	}

	private AssignmentView create(AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable OverrideInput override, NewAssignment.@Nullable RecordedAcceptance response) {
		return create(this.occurrence, staffing().lockVersion(), mode, providerId, override, response);
	}

	private AssignmentView create(UUID occurrenceId, long lockVersion, AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable OverrideInput override, NewAssignment.@Nullable RecordedAcceptance response) {
		return MarketScope.call(ETHIOPIA,
				() -> this.assignments.create(input(occurrenceId, lockVersion, mode, providerId, override, response),
						this.staff, "test-key-" + UuidV7.next(), PATH));
	}

	private static NewAssignment input(UUID occurrenceId, long lockVersion, AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable OverrideInput override, NewAssignment.@Nullable RecordedAcceptance response) {
		return new NewAssignment(occurrenceId, lockVersion, occurrenceId, providerId, mode, override, null, false,
				response);
	}

	private StaffingView replace(long lockVersion, StaffingSlotsChange.Slot... slots) {
		return MarketScope.call(ETHIOPIA, () -> this.staffing.replaceSlots(this.occurrence,
				new StaffingSlotsChange(lockVersion, List.of(slots)), this.staff));
	}

	private AssignmentView get(UUID assignmentId) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.get(assignmentId));
	}

	private StaffingView staffing() {
		return staffing(this.occurrence);
	}

	private StaffingView staffing(UUID occurrenceId) {
		return MarketScope.call(ETHIOPIA, () -> this.staffing.get(occurrenceId));
	}

	/**
	 * Cancels the assignment's timers, so that the timer runner, which reads the same test clock, cannot reach the
	 * record before the step under test does once the clock passes their due time.
	 */
	private void stopTimers(UUID assignmentId) {
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId);
		MarketScope.run(ETHIOPIA, () -> List.of(AssignmentService.CANDIDATE_HOLD_ACTION,
				AssignmentService.WINDOW_OPEN_ACTION, AssignmentService.RESPONSE_ACTION)
			.forEach(action -> this.timers.cancel(target, action)));
	}

	private Timer timer(UUID assignmentId, String action) {
		return MarketScope.call(ETHIOPIA,
				() -> this.timers.findByTarget(TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId)))
			.stream()
			.filter(timer -> timer.action().equals(action))
			.findFirst()
			.orElseThrow();
	}

	private long commitments(UUID assignmentId) {
		return this.jdbc.sql("SELECT count(*) FROM provider_time_blocks WHERE owner_id = :id AND kind = 'COMMITMENT'")
			.param("id", assignmentId)
			.query(Long.class)
			.single();
	}

	private long activeCommitments(UUID assignmentId) {
		return this.jdbc
			.sql("SELECT count(*) FROM provider_time_blocks WHERE owner_id = :id AND kind = 'COMMITMENT' AND active")
			.param("id", assignmentId)
			.query(Long.class)
			.single();
	}

	private static List<InputError> invalid(Supplier<?> call) {
		try {
			call.get();
		}
		catch (InvalidAssignmentInputException ex) {
			return ex.errors();
		}
		throw new AssertionError("Not refused as invalid input");
	}

}
