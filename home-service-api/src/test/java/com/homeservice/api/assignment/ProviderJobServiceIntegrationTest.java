package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The provider app's offers and jobs against the real database (Plan P1.C1b-2; assignment.yaml JOB
 * OFFERS, CUSTOMER DATA IN OFFERS AND JOBS, OFFLINE AND RETRIES): accepting inside the window only,
 * declining, withdrawing before the visit only, replacement, the released details and the
 * Idempotency-Key of each answer.
 */
@IntegrationTest
class ProviderJobServiceIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: outside the illustrative quiet hours. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Tuesday 3 May 2033, 10:00 to 12:00 in Addis Ababa (07:00 to 09:00 UTC). */
	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final String PATH = "/api/v1/provider/job-offers/test/acceptance";

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	ProviderJobService jobs;

	@Autowired
	StaffingService staffing;

	@Autowired
	Timers timers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	TransactionTemplate transactions;

	StaffingTestData data;

	UUID staff;

	UUID provider;

	UUID account;

	UUID occurrence;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = UuidV7.next();
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.account = link(this.provider);
		this.occurrence = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- Offers ----

	@Test
	void anOpenOfferShowsTheAreaThePayAndNoHouseholdDetails() {
		AssignmentView offered = offer(this.provider);

		List<MyJobOfferView> offers = inMarket(() -> this.jobs.offers(this.account));

		assertThat(offers).singleElement().satisfies(offer -> {
			assertThat(offer.assignmentId()).isEqualTo(offered.id());
			assertThat(offer.status()).isEqualTo(MyJobOfferStatus.OPEN);
			assertThat(offer.role()).isEqualTo(AssignmentRole.LEAD);
			assertThat(offer.teamSize()).isEqualTo(1);
			assertThat(offer.serviceCode()).isEqualTo("house-cleaning");
			assertThat(offer.area().id()).isEqualTo(AssignmentTestData.BOLE);
			assertThat(offer.pay().total()).isEqualTo(Money.of("200.00", "ETB"));
			assertThat(offer.respondBy()).isEqualTo(offered.respondBy());
			assertThat(offer.decidedAt()).isNull();
			assertThat(offer.orderedActions()).containsExactly(MyJobAction.ACCEPT, MyJobAction.DECLINE);
		});
	}

	@Test
	void anAcceptanceInsideTheWindowCommitsTheProvidersTime() {
		AssignmentView offered = offer(this.provider);
		Instant tapped = NOW.minusSeconds(5);
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(10)));

		MyJobView job = accept(offered.id(), tapped, "test-key-" + UuidV7.next());

		assertThat(job.assignmentId()).isEqualTo(offered.id());
		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.NOT_YET_RELEASED);
		assertThat(job.details()).isNull();
		AssignmentView accepted = get(offered.id());
		assertThat(accepted.status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(accepted.response()).isNotNull();
		assertThat(accepted.response().channel()).isEqualTo(ResponseChannel.APP);
		assertThat(accepted.response().deviceRecordedAt()).isEqualTo(tapped);
		assertThat(accepted.history().getLast().actorType()).isEqualTo(ActorType.PROVIDER);
		assertThat(activeCommitments(offered.id())).isEqualTo(1);
		assertThat(this.data.assignedLock(this.occurrence)).isTrue();
		assertThat(inMarket(() -> this.jobs.offer(this.account, offered.id())).status())
			.isEqualTo(MyJobOfferStatus.ACCEPTED);
	}

	@Test
	void anAcceptanceAfterRespondByIsRefusedAndTheRefusalIsKeptForItsKey() {
		AssignmentView offered = offer(this.provider);
		stopTimers(offered.id());
		this.clock.fixAt(offered.respondBy());
		String key = "test-key-" + UuidV7.next();

		assertThatExceptionOfType(JobOfferUnavailableException.class)
			.isThrownBy(() -> accept(offered.id(), null, key));

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(activeCommitments(offered.id())).isZero();
		assertThatExceptionOfType(IdempotentRefusalReplayException.class)
			.isThrownBy(() -> accept(offered.id(), null, key))
			.satisfies(replay -> assertThat(replay.getBody().getType().toString())
				.isEqualTo(JobOfferUnavailableException.TYPE));
	}

	@Test
	void aRetriedAcceptanceAnswersWithTheJobAsItIsNow() {
		AssignmentView offered = offer(this.provider);
		String key = "test-key-" + UuidV7.next();
		accept(offered.id(), null, key);

		MyJobView again = accept(offered.id(), null, key);

		assertThat(again.assignmentId()).isEqualTo(offered.id());
		assertThat(get(offered.id()).history()).extracting(AssignmentView.HistoryEntry::to)
			.containsExactly(AssignmentStatus.CANDIDATE_IDENTIFIED, AssignmentStatus.AWAITING_RESPONSE,
					AssignmentStatus.ACCEPTED);
	}

	@Test
	void aDeclineEndsTheOfferAndReleasesTheHold() {
		AssignmentView offered = offer(this.provider);
		String key = "test-key-" + UuidV7.next();

		MyJobOfferView declined = inMarket(() -> this.jobs.decline(this.account, offered.id(),
				JobDeclineReasonCode.NOT_AVAILABLE, null, key, PATH));

		assertThat(declined.status()).isEqualTo(MyJobOfferStatus.DECLINED);
		assertThat(declined.decidedAt()).isEqualTo(NOW);
		assertThat(declined.orderedActions()).isEmpty();
		AssignmentView ended = get(offered.id());
		assertThat(ended.status()).isEqualTo(AssignmentStatus.DECLINED);
		assertThat(ended.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_DECLINED);
		assertThat(ended.response().declineReasonCode()).isEqualTo(JobDeclineReasonCode.NOT_AVAILABLE);
		assertThat(ended.hold() == null || ended.hold().status() != ProviderHoldStatus.ACTIVE).isTrue();
		assertThat(inMarket(() -> this.jobs.offers(this.account))).isEmpty();
		// The retry answers with the offer as it is now, and nothing changes again.
		assertThat(inMarket(() -> this.jobs.decline(this.account, offered.id(), JobDeclineReasonCode.NOT_AVAILABLE,
				null, key, PATH)).status()).isEqualTo(MyJobOfferStatus.DECLINED);
	}

	@Test
	void aDeclineAfterRespondByIsRefused() {
		AssignmentView offered = offer(this.provider);
		stopTimers(offered.id());
		this.clock.fixAt(offered.respondBy());

		assertThatExceptionOfType(JobOfferUnavailableException.class).isThrownBy(() -> inMarket(
				() -> this.jobs.decline(this.account, offered.id(), null, null, "test-key-" + UuidV7.next(), PATH)));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
	}

	@Test
	void anAssignmentNeverOfferedToTheProviderInTheAppIsNotFound() {
		AssignmentView candidate = create(AssignmentMode.IDENTIFY_CANDIDATE, this.provider, null);
		UUID other = this.data.cleaner("Other", 300, NOW);
		UUID otherAccount = link(other);

		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.offer(this.account, candidate.id())));
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> accept(candidate.id(), null, "test-key-" + UuidV7.next()));
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.offer(otherAccount, candidate.id())));
		assertThat(get(candidate.id()).status()).isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);
	}

	@Test
	void anotherProvidersOfferIsNotFound() {
		AssignmentView offered = offer(this.provider);
		UUID otherAccount = link(this.data.cleaner("Other", 300, NOW));

		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.offer(otherAccount, offered.id())));
		assertThatExceptionOfType(AssignmentNotFoundException.class).isThrownBy(() -> inMarket(
				() -> this.jobs.accept(otherAccount, offered.id(), null, "test-key-" + UuidV7.next(), PATH)));
		assertThatExceptionOfType(AssignmentNotFoundException.class).isThrownBy(() -> inMarket(
				() -> this.jobs.decline(otherAccount, offered.id(), null, null, "test-key-" + UuidV7.next(), PATH)));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		accept(offered.id(), null, "test-key-" + UuidV7.next());
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.job(otherAccount, offered.id())));
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.jobs.withdraw(otherAccount, offered.id(),
					JobWithdrawalReasonCode.UNABLE_TO_ATTEND, null, "test-key-" + UuidV7.next(), PATH)));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void aDeviceTimeAheadOfTheServerIsAcceptedWithinTheTolerance() {
		AssignmentView offered = offer(this.provider);

		accept(offered.id(), NOW.plus(Duration.ofMinutes(2)), "test-key-" + UuidV7.next());

		assertThat(get(offered.id()).response().deviceRecordedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
	}

	@Test
	void aDeviceTimeInTheFutureIsRefused() {
		AssignmentView offered = offer(this.provider);

		assertThatExceptionOfType(InvalidAssignmentInputException.class)
			.isThrownBy(() -> accept(offered.id(), NOW.plus(Duration.ofMinutes(2)).plusSeconds(1),
					"test-key-" + UuidV7.next()))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidAssignmentInputException.InputError::code)
				.containsExactly("in_future"));
	}

	// ---- Jobs and their details ----

	@Test
	void theDetailsAreReleasedInTheirWindowWithPhoneNumbersMasked() {
		this.occurrence = this.data.occurrence(VISIT_DAY.plusDays(1), LocalTime.of(10, 0), Duration.ofHours(2), true,
				"Example", "Call +251 900 000 000 at the gate, room 12");
		AssignmentView offered = offer(this.provider);
		accept(offered.id(), null, "test-key-" + UuidV7.next());
		Instant starts = STARTS.plus(Duration.ofDays(1));
		this.clock.fixAt(starts.minus(Duration.ofHours(24)).minusSeconds(1));
		assertThat(inMarket(() -> this.jobs.job(this.account, offered.id())).detailsStatus())
			.isEqualTo(MyJobDetailsStatus.NOT_YET_RELEASED);
		this.clock.fixAt(starts.minus(Duration.ofHours(24)));

		MyJobView job = inMarket(() -> this.jobs.job(this.account, offered.id()));

		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.RELEASED);
		assertThat(job.detailsAvailableFrom()).isEqualTo(starts.minus(Duration.ofHours(24)));
		assertThat(job.offlineRetainUntil()).isEqualTo(starts.plus(Duration.ofHours(4)));
		assertThat(job.details()).isNotNull();
		assertThat(job.details().customerFirstName()).isEqualTo("Example");
		assertThat(job.details().customerNotes()).isEqualTo("Call +*** *** *** *** at the gate, room 12");
		assertThat(job.details().address()).containsEntry("woreda", "Example 00");
		assertThat(job.details().location()).isEqualTo(AssignmentTestData.BOLE_PIN);
		assertThat(job.details().team()).isEmpty();
		assertThat(job.orderedActions()).containsExactly(MyJobAction.WITHDRAW);
		assertThat(inMarket(() -> this.jobs.jobs(this.account, null, null))).extracting(MyJobView::assignmentId)
			.containsExactly(offered.id());
		// The visit ends: the details are no longer shown.
		this.clock.fixAt(starts.plus(Duration.ofHours(4)));
		assertThat(inMarket(() -> this.jobs.job(this.account, offered.id())).detailsStatus())
			.isEqualTo(MyJobDetailsStatus.ENDED);
	}

	@Test
	void aJobCardWithoutTheFirstNameHasNoDetailsToShow() {
		AssignmentView offered = offer(this.provider);
		accept(offered.id(), null, "test-key-" + UuidV7.next());
		this.clock.fixAt(STARTS.minus(Duration.ofHours(1)));

		MyJobView job = inMarket(() -> this.jobs.job(this.account, offered.id()));

		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.WITHHELD);
		assertThat(job.details()).isNull();
	}

	@Test
	void aSuspendedProviderGetsNoDetails() {
		UUID job = releasedJob();
		this.jdbc.sql("UPDATE providers SET status = 'SUSPENDED' WHERE id = :id").param("id", this.provider).update();

		assertWithheld(job);
	}

	@Test
	void aProviderNoLongerEligibleForTheServiceGetsNoDetails() {
		UUID job = releasedJob();
		this.jdbc.sql("""
				UPDATE provider_category_activations
				SET active = false, deactivated_at = now(), deactivated_by_type = 'STAFF'
				WHERE provider_id = :id""")
			.param("id", this.provider)
			.update();

		assertWithheld(job);
	}

	@Test
	void theDetailsOfAVisitOnATierThatNeedsAMeetAndGreetAreWithheld() {
		UUID job = releasedJob();
		// The agreement's snapshot never changes (scheduling's trigger); as the erasure job would, this
		// test disables the trigger for its own update only, in one transaction.
		this.transactions.executeWithoutResult(status -> {
			this.jdbc.sql("ALTER TABLE agreements DISABLE TRIGGER agreements_keep_job_details").update();
			this.jdbc.sql("UPDATE agreements SET risk_tier_code = 'enhanced-safeguarding' "
					+ "WHERE id = (SELECT agreement_id FROM occurrences WHERE id = :id)")
				.param("id", this.occurrence)
				.update();
			this.jdbc.sql("ALTER TABLE agreements ENABLE TRIGGER agreements_keep_job_details").update();
		});

		assertWithheld(job);
	}

	@Test
	void theDetailsEndWithTheVisit() {
		AssignmentView offered = offer(this.provider);
		accept(offered.id(), null, "test-key-" + UuidV7.next());
		this.data.occurrenceStatus(this.occurrence, OccurrenceStatus.COMPLETED);
		this.clock.fixAt(STARTS.plus(Duration.ofHours(1)));

		MyJobView job = inMarket(() -> this.jobs.job(this.account, offered.id()));

		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.ENDED);
		assertThat(job.orderedActions()).isEmpty();
	}

	@Test
	void theListRefusesARangeThatIsBackwardsOrTooLong() {
		assertThatExceptionOfType(InvalidDateRangeException.class).isThrownBy(
				() -> inMarket(() -> this.jobs.jobs(this.account, VISIT_DAY, VISIT_DAY.minusDays(1))));
		assertThatExceptionOfType(InvalidDateRangeException.class).isThrownBy(
				() -> inMarket(() -> this.jobs.jobs(this.account, VISIT_DAY, VISIT_DAY.plusDays(32))));
		assertThat(inMarket(() -> this.jobs.jobs(this.account, VISIT_DAY, VISIT_DAY.plusDays(31)))).isEmpty();
	}

	@Test
	void aJobOutsideTheRangeIsNotListed() {
		AssignmentView offered = offer(this.provider);
		accept(offered.id(), null, "test-key-" + UuidV7.next());

		assertThat(inMarket(() -> this.jobs.jobs(this.account, VISIT_DAY.plusDays(1), VISIT_DAY.plusDays(3))))
			.isEmpty();
		assertThat(inMarket(() -> this.jobs.jobs(this.account, VISIT_DAY, VISIT_DAY))).hasSize(1);
	}

	// ---- Withdrawal ----

	@Test
	void aWithdrawalBeforeTheVisitReleasesTheProvider() {
		AssignmentView accepted = recordAccepted(this.provider);
		String key = "test-key-" + UuidV7.next();

		withdraw(accepted.id(), key);

		AssignmentView released = get(accepted.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_WITHDREW);
		assertThat(released.ended().withdrawalReasonCode()).isEqualTo("UNABLE_TO_ATTEND");
		assertThat(released.history().getLast().actorType()).isEqualTo(ActorType.PROVIDER);
		assertThat(activeCommitments(accepted.id())).isZero();
		assertThat(this.data.assignedLock(this.occurrence)).isFalse();
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.job(this.account, accepted.id())));
		// The retry answers as the first did.
		withdraw(accepted.id(), key);
		assertThatExceptionOfType(AssignmentNotFoundException.class)
			.isThrownBy(() -> withdraw(accepted.id(), "test-key-" + UuidV7.next()));
	}

	@Test
	void aWithdrawalOnceTheProviderHasSetOffIsRefused() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.data.occurrenceStatus(this.occurrence, OccurrenceStatus.EN_ROUTE);

		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> withdraw(accepted.id(), "test-key-" + UuidV7.next()));
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(activeCommitments(accepted.id())).isEqualTo(1);
	}

	@Test
	void aWithdrawalAfterTheStartIsRefused() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(STARTS);

		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> withdraw(accepted.id(), "test-key-" + UuidV7.next()));
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
	}

	// ---- Replacement ----

	@Test
	void anAcceptedReplacementReleasesTheReplacedProviderFirst() {
		AssignmentView accepted = recordAccepted(this.provider);
		UUID other = this.data.cleaner("Other", 300, NOW);
		UUID otherAccount = link(other);

		AssignmentView replacement = replace(accepted, other, AssignmentMode.OFFER, null);

		assertThat(replacement.status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(replacement.replacesAssignmentId()).isEqualTo(accepted.id());
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);

		inMarket(() -> this.jobs.accept(otherAccount, replacement.id(), null, "test-key-" + UuidV7.next(), PATH));

		AssignmentView replaced = get(accepted.id());
		assertThat(replaced.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(replaced.ended().reason()).isEqualTo(AssignmentEndReason.REPLACED);
		assertThat(replaced.replacedByAssignmentId()).isEqualTo(replacement.id());
		assertThat(activeCommitments(accepted.id())).isZero();
		assertThat(get(replacement.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(activeCommitments(replacement.id())).isEqualTo(1);
		assertThat(this.data.assignedLock(this.occurrence)).isTrue();
	}

	@Test
	void aRecordedReplacementReleasesTheReplacedProviderAtOnce() {
		AssignmentView accepted = recordAccepted(this.provider);
		UUID other = this.data.cleaner("Other", 300, NOW);

		AssignmentView replacement = replace(accepted, other, AssignmentMode.RECORD_ACCEPTANCE,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));

		assertThat(replacement.status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(get(accepted.id()).ended().reason()).isEqualTo(AssignmentEndReason.REPLACED);
		assertThat(activeCommitments(accepted.id())).isZero();
		assertThat(activeCommitments(replacement.id())).isEqualTo(1);
	}

	@Test
	void aReplacementOfAReplacedProviderWhoWithdrewMeanwhileIsAPlainAcceptance() {
		AssignmentView accepted = recordAccepted(this.provider);
		UUID other = this.data.cleaner("Other", 300, NOW);
		UUID otherAccount = link(other);
		AssignmentView replacement = replace(accepted, other, AssignmentMode.OFFER, null);
		withdraw(accepted.id(), "test-key-" + UuidV7.next());

		inMarket(() -> this.jobs.accept(otherAccount, replacement.id(), null, "test-key-" + UuidV7.next(), PATH));

		AssignmentView withdrew = get(accepted.id());
		assertThat(withdrew.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_WITHDREW);
		assertThat(get(replacement.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(this.data.assignedLock(this.occurrence)).isTrue();
	}

	@Test
	void aSecondReplacementWhileOneIsPendingIsRefused() {
		AssignmentView accepted = recordAccepted(this.provider);
		replace(accepted, this.data.cleaner("Other", 300, NOW), AssignmentMode.OFFER, null);

		assertThatExceptionOfType(AssignmentStateConflictException.class).isThrownBy(
				() -> replace(get(accepted.id()), this.data.cleaner("Third", 600, NOW), AssignmentMode.OFFER, null));
	}

	@Test
	void aReleasedAssignmentCannotBeReplaced() {
		AssignmentView accepted = recordAccepted(this.provider);
		AssignmentView released = inMarket(() -> this.assignments.release(accepted.id(),
				new AssignmentEnding(accepted.lockVersion(), StaffEndReasonCode.STAFFING_CHANGED, null), this.staff));

		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> replace(released, this.data.cleaner("Other", 300, NOW), AssignmentMode.OFFER, null));
		assertThat(assignmentsOfOccurrence()).isEqualTo(1);
	}

	@Test
	void aDeclinedAssignmentCannotBeReplaced() {
		AssignmentView offered = offer(this.provider);
		inMarket(() -> this.jobs.decline(this.account, offered.id(), null, null, "test-key-" + UuidV7.next(), PATH));

		assertThatExceptionOfType(AssignmentStateConflictException.class).isThrownBy(
				() -> replace(get(offered.id()), this.data.cleaner("Other", 300, NOW), AssignmentMode.OFFER, null));
		assertThat(assignmentsOfOccurrence()).isEqualTo(1);
	}

	@Test
	void onlyAnAcceptedAssignmentCanBeReplaced() {
		AssignmentView offered = offer(this.provider);

		assertThatExceptionOfType(AssignmentStateConflictException.class)
			.isThrownBy(() -> replace(offered, this.data.cleaner("Other", 300, NOW), AssignmentMode.OFFER, null));
	}

	// ---- Helpers ----

	/**
	 * An accepted job of the provider on a visit whose job card has a fake first name and notes, with
	 * the clock inside its release window and the details shown: what the withholding tests change.
	 */
	private UUID releasedJob() {
		this.occurrence = this.data.occurrence(VISIT_DAY.plusDays(1), LocalTime.of(10, 0), Duration.ofHours(2), true,
				"Example", "Ring the example bell");
		AssignmentView offered = offer(this.provider);
		accept(offered.id(), null, "test-key-" + UuidV7.next());
		this.clock.fixAt(STARTS.plus(Duration.ofDays(1)).minus(Duration.ofHours(1)));
		assertThat(inMarket(() -> this.jobs.job(this.account, offered.id())).detailsStatus())
			.isEqualTo(MyJobDetailsStatus.RELEASED);
		return offered.id();
	}

	private void assertWithheld(UUID assignmentId) {
		MyJobView job = inMarket(() -> this.jobs.job(this.account, assignmentId));
		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.WITHHELD);
		assertThat(job.details()).isNull();
		assertThat(inMarket(() -> this.jobs.jobs(this.account, null, null))).singleElement()
			.satisfies(listed -> assertThat(listed.details()).isNull());
	}

	private long assignmentsOfOccurrence() {
		return this.jdbc.sql("SELECT count(*) FROM assignments WHERE occurrence_id = :id")
			.param("id", this.occurrence)
			.query(Long.class)
			.single();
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

	private AssignmentView offer(UUID providerId) {
		return create(AssignmentMode.OFFER, providerId, null);
	}

	private AssignmentView recordAccepted(UUID providerId) {
		return create(AssignmentMode.RECORD_ACCEPTANCE, providerId,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));
	}

	private AssignmentView create(AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable RecordedAcceptance response) {
		long lockVersion = inMarket(() -> this.staffing.get(this.occurrence)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(this.occurrence, lockVersion, this.occurrence,
				providerId, mode, null, null, false, response), this.staff, "test-key-" + UuidV7.next(),
				"/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	private AssignmentView replace(AssignmentView replaced, UUID providerId, AssignmentMode mode,
			NewAssignment.@Nullable RecordedAcceptance response) {
		return inMarket(() -> this.assignments.replace(replaced.id(),
				new NewReplacement(replaced.lockVersion(), providerId, mode, null, null, false, response), this.staff,
				"test-key-" + UuidV7.next(), "/api/v1/admin/assignments/test/replacement"));
	}

	private MyJobView accept(UUID assignmentId, @Nullable Instant recordedAt, String key) {
		return inMarket(() -> this.jobs.accept(this.account, assignmentId, recordedAt, key, PATH));
	}

	private void withdraw(UUID assignmentId, String key) {
		MarketScope.run(ETHIOPIA, () -> this.jobs.withdraw(this.account, assignmentId,
				JobWithdrawalReasonCode.UNABLE_TO_ATTEND, null, key, "/api/v1/provider/jobs/test/withdrawal"));
	}

	private AssignmentView get(UUID assignmentId) {
		return inMarket(() -> this.assignments.get(assignmentId));
	}

	private static <T> T inMarket(java.util.function.Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

	/** Cancels the assignment's timers, so the timer runner cannot reach it before the step under test. */
	private void stopTimers(UUID assignmentId) {
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId);
		MarketScope.run(ETHIOPIA, () -> List.of(AssignmentService.CANDIDATE_HOLD_ACTION,
				AssignmentService.WINDOW_OPEN_ACTION, AssignmentService.RESPONSE_ACTION)
			.forEach(action -> this.timers.cancel(target, action)));
	}

	private long activeCommitments(UUID assignmentId) {
		return this.jdbc
			.sql("SELECT count(*) FROM provider_time_blocks WHERE owner_id = :id AND kind = 'COMMITMENT' AND active")
			.param("id", assignmentId)
			.query(Long.class)
			.single();
	}

}
