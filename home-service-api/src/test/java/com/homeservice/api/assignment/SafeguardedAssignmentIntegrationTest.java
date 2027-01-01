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
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.support.MeetAndGreetRevocationReason;
import com.homeservice.api.support.MeetAndGreetService;
import com.homeservice.api.support.MeetAndGreetView;
import com.homeservice.api.support.SafeguardingTestData;

/**
 * Assignment with the safeguarding clearance support records (Plan P1.S1-1; support.yaml CLEARANCE,
 * Q9, Q11): a provider of an enhanced-tier visit is assignable only with the tier's checks, the
 * safeguarding training and an APPROVED meet-and-greet with that household, checked again inside
 * every later step; a revocation releases the provider from that household's later visits and
 * cancels their offers there; any other clearance lost after acceptance flags the slot and
 * withholds the job's details, cancelling nothing; and every read of the released details by the
 * provider, the acceptance's answer included, writes an access-log entry. Fake data only.
 */
@IntegrationTest
class SafeguardedAssignmentIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Wednesday 4 May 2033, 10:00 to 12:00 in Addis Ababa (07:00 to 09:00 UTC). */
	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 4);

	static final Instant STARTS = Instant.parse("2033-05-04T07:00:00Z");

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
	CandidateSearch search;

	@Autowired
	AgreementService agreements;

	@Autowired
	MeetAndGreetService meetAndGreets;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	SafeguardingGate gate;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	SafeguardingTestData safeguarding;

	String care;

	UUID household;

	UUID occurrence;

	UUID agreement;

	UUID provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.safeguarding = new SafeguardingTestData(this.context);
		this.care = this.data.providers.enhancedService(NOW);
		this.household = UuidV7.next();
		this.occurrence = this.data.occurrence(this.care, this.household, VISIT_DAY, LocalTime.of(10, 0),
				Duration.ofHours(2), true, "Example", "Ring the example bell");
		this.agreement = inMarket(() -> this.agreements.occurrence(this.occurrence)).agreementId();
		this.provider = cleared("Near", 0);
	}

	@AfterEach
	void tearDown() {
		this.safeguarding.deleteAll();
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void aProviderIsAssignableOnlyWithAnApprovedMeetAndGreetWithThatHousehold() {
		assertRefused(this.provider, "meet_and_greet_not_recorded");

		UUID otherHousehold = UuidV7.next();
		UUID otherOccurrence = this.data.occurrence(this.care, otherHousehold, VISIT_DAY.plusDays(1),
				LocalTime.of(10, 0), Duration.ofHours(2), true, "Example", null);
		this.safeguarding.approved(this.provider,
				inMarket(() -> this.agreements.occurrence(otherOccurrence)).agreementId(), RECORDER, OFFICER);
		assertRefused(this.provider, "meet_and_greet_not_recorded");

		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		assertThat(offer(this.provider).providerId()).isEqualTo(this.provider);
	}

	@Test
	void anApprovedMeetAndGreetDoesNotStandInForTheSafeguardingTraining() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		withdrawTraining(this.provider);

		assertRefused(this.provider, "safeguarding_requirement_not_met");
	}

	@Test
	void candidateSearchListsTheUnclearedWithTheirSafeguardingBlocker() {
		UUID untrained = cleared("Untrained", 50);
		UUID stranger = cleared("Stranger", 100);
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		this.safeguarding.approved(untrained, this.agreement, RECORDER, OFFICER);
		withdrawTraining(untrained);
		UUID request = this.data.providers.requestTarget(this.care, AssignmentTestData.BOLE_PIN,
				AssignmentTestData.BOLE, "enhanced-safeguarding", this.household);

		CandidateSearchView result = inMarket(() -> this.search.search(CandidateSearchIntegrationTest.query(request)
			.build(), new CandidateSearch.Caller(UuidV7.next(), true)));

		assertThat(result.candidates()).extracting(CandidateSearchView.Candidate::providerId)
			.contains(this.provider)
			.doesNotContain(untrained, stranger);
		assertThat(blockers(result, untrained)).contains(CandidateBlockerCode.SAFEGUARDING_REQUIREMENT_NOT_MET)
			.doesNotContain(CandidateBlockerCode.MEET_AND_GREET_NOT_RECORDED);
		assertThat(blockers(result, stranger)).contains(CandidateBlockerCode.MEET_AND_GREET_NOT_RECORDED);
	}

	@Test
	void theReleasedDetailsAreLoggedAndALostClearanceFlagsTheSlotAndWithholdsThemCancellingNothing() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		UUID account = link(this.provider);
		AssignmentView offered = offer(this.provider);
		inMarket(() -> this.jobs.accept(account, offered.id(), null, "test-key-" + UuidV7.next(),
				"/api/v1/provider/job-offers/test/acceptance"));
		this.clock.fixAt(STARTS.minus(Duration.ofHours(1)));

		MyJobView job = inMarket(() -> this.jobs.job(account, offered.id()));

		assertThat(job.detailsStatus()).isEqualTo(MyJobDetailsStatus.RELEASED);
		assertThat(job.details()).isNotNull();
		assertThat(accessEntries(offered.id())).containsExactly(
				"PROVIDER " + this.provider + " ASSIGNED_PROVIDER " + this.household + " job-details getMyJob");
		inMarket(() -> this.jobs.jobs(account, null, null));
		assertThat(accessEntries(offered.id())).as("the list shows the details too").hasSize(2);
		assertThat(slotAttention()).doesNotContain(StaffingAttention.PROVIDER_NOT_ELIGIBLE);

		// A clearance lost otherwise than by a revocation (here the training) ends nothing (P1.S1-2).
		withdrawTraining(this.provider);

		MyJobView withheld = inMarket(() -> this.jobs.job(account, offered.id()));
		assertThat(withheld.detailsStatus()).isEqualTo(MyJobDetailsStatus.WITHHELD);
		assertThat(withheld.details()).isNull();
		assertThat(accessEntries(offered.id())).as("nothing shown, nothing logged").hasSize(2);
		assertThat(slotAttention()).contains(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
		assertThat(inMarket(() -> this.assignments.get(offered.id())).status()).as("nothing cancelled")
			.isEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void acceptingInsideTheReleaseWindowLogsTheDetailsItAnswersWith() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		UUID account = link(this.provider);
		this.clock.fixAt(STARTS.minus(Duration.ofHours(20)));
		AssignmentView offered = offer(this.provider);

		MyJobView accepted = inMarket(() -> this.jobs.accept(account, offered.id(), null,
				"test-key-" + UuidV7.next(), "/api/v1/provider/job-offers/test/acceptance"));

		assertThat(accepted.detailsStatus()).isEqualTo(MyJobDetailsStatus.RELEASED);
		assertThat(accessEntries(offered.id())).containsExactly("PROVIDER " + this.provider + " ASSIGNED_PROVIDER "
				+ this.household + " job-details acceptMyJobOffer");
	}

	@Test
	void offeringAnIdentifiedCandidateChecksTheClearanceAgain() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		AssignmentView identified = create(this.provider, AssignmentMode.IDENTIFY_CANDIDATE);
		withdrawTraining(this.provider);

		assertThatExceptionOfType(InvalidAssignmentInputException.class)
			.isThrownBy(() -> inMarket(() -> this.assignments.offer(identified.id(), identified.lockVersion(), false,
					UuidV7.next())))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidAssignmentInputException.InputError::code)
				.contains("safeguarding_requirement_not_met"));
		assertThat(status(identified.id())).isEqualTo(AssignmentStatus.CANDIDATE_IDENTIFIED);
	}

	@Test
	void recordingAnAcceptanceChecksTheClearanceAgain() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		AssignmentView offered = offer(this.provider);
		withdrawTraining(this.provider);

		assertThatExceptionOfType(InvalidAssignmentInputException.class)
			.isThrownBy(() -> inMarket(() -> this.assignments.recordResponse(offered.id(),
					new AssignmentAnswer(offered.lockVersion(), RecordedResponse.ACCEPTED, ResponseChannel.PHONE, NOW,
							null, null),
					UuidV7.next())))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidAssignmentInputException.InputError::code)
				.contains("safeguarding_requirement_not_met"));
		assertThat(status(offered.id())).isNotEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void theProvidersAcceptanceChecksTheClearanceAgain() {
		this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		UUID account = link(this.provider);
		AssignmentView offered = offer(this.provider);
		withdrawTraining(this.provider);

		assertThatExceptionOfType(JobOfferUnavailableException.class)
			.isThrownBy(() -> inMarket(() -> this.jobs.accept(account, offered.id(), null, "test-key-" + UuidV7.next(),
					"/api/v1/provider/job-offers/test/acceptance")));
		assertThat(status(offered.id())).isNotEqualTo(AssignmentStatus.ACCEPTED);
	}

	@Test
	void aRevocationReleasesTheProviderFromTheHouseholdsLaterVisitsAndCancelsTheirOffers() {
		MeetAndGreetView approved = this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		UUID account = link(this.provider);
		AssignmentView accepted = offer(this.provider);
		inMarket(() -> this.jobs.accept(account, accepted.id(), null, "test-key-" + UuidV7.next(),
				"/api/v1/provider/job-offers/test/acceptance"));
		UUID elsewhere = this.data.occurrence(this.care, UuidV7.next(), VISIT_DAY.plusDays(1), LocalTime.of(10, 0),
				Duration.ofHours(2), true, "Example", null);
		// Approved before the offers: recording its outcome moves the clock, which would expire them.
		this.safeguarding.approved(this.provider, inMarket(() -> this.agreements.occurrence(elsewhere)).agreementId(),
				RECORDER, OFFICER);
		AssignmentView otherHousehold = offer(this.provider, elsewhere);
		UUID later = this.data.occurrence(this.care, this.household, VISIT_DAY.plusDays(2), LocalTime.of(10, 0),
				Duration.ofHours(2), true, "Example", null);
		AssignmentView pending = offer(this.provider, later);

		inMarket(() -> this.meetAndGreets.revoke(OFFICER, approved.id(), approved.lockVersion(),
				MeetAndGreetRevocationReason.SAFEGUARDING_CONCERN, null));
		ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30), () -> List.of(approved.id()), () -> true);

		AssignmentView released = inMarket(() -> this.assignments.get(accepted.id()));
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended()).isNotNull();
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.SAFEGUARDING_REVOKED);
		assertThat(released.history().getLast().to()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.history().getLast().actorType()).isEqualTo(ActorType.SYSTEM);
		assertThat(released.history().getLast().reasonCode()).isEqualTo("SAFEGUARDING_REVOKED");
		AssignmentView cancelled = inMarket(() -> this.assignments.get(pending.id()));
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.SAFEGUARDING_REVOKED);
		assertThat(status(otherHousehold.id())).as("another household's clearance stands")
			.isEqualTo(otherHousehold.status());
		assertThat(inMarket(() -> this.agreements.occurrence(this.occurrence)).status().isOpen())
			.as("the visit stays, unstaffed")
			.isTrue();
		assertThat(slotAttention()).as("staff see why the slot is open again")
			.contains(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
	}

	@Test
	void aRevocationLeavesTheHouseholdsWorkInAnotherCategoryWithItsOwnApproval() {
		String otherCategory = this.data.providers.enhancedService(NOW, "test-second");
		activate(this.provider, "test-second");
		MeetAndGreetView approved = this.safeguarding.approved(this.provider, this.agreement, RECORDER, OFFICER);
		UUID second = this.data.occurrence(otherCategory, this.household, VISIT_DAY.plusDays(3), LocalTime.of(10, 0),
				Duration.ofHours(2), true, "Example", null);
		this.safeguarding.approved(this.provider, inMarket(() -> this.agreements.occurrence(second)).agreementId(),
				RECORDER, OFFICER);
		AssignmentView first = offer(this.provider);
		AssignmentView covered = offer(this.provider, second);

		inMarket(() -> this.meetAndGreets.revoke(OFFICER, approved.id(), approved.lockVersion(),
				MeetAndGreetRevocationReason.SAFEGUARDING_CONCERN, null));
		ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30), () -> List.of(approved.id()), () -> true);

		assertThat(status(first.id())).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(status(covered.id())).as("the other category's own approval still clears the provider")
			.isEqualTo(covered.status());
	}

	@Test
	void anUnknownServiceIsNotClearedAndTheCallersTransactionCommits() {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);

		Boolean cleared = inMarket(() -> transaction.execute(status -> this.gate.cleared("test-no-such-service",
				"enhanced-safeguarding", this.household, false, this.provider)));

		assertThat(cleared).as("an unknown service is not cleared, and the transaction commits").isFalse();
	}

	/** An eligible cleaner with the enhanced tier's checks and the safeguarding training. */
	private UUID cleared(String firstName, double eastMeters) {
		UUID id = this.data.cleaner(firstName, eastMeters, NOW);
		this.data.providers.passEnhancedChecks(List.of(id), NOW);
		this.safeguarding.completeTraining(id, NOW);
		return id;
	}

	/** Activates the provider in the category with a skill of it, as provider onboarding would. */
	private void activate(UUID providerId, String categoryCode) {
		this.jdbc.sql("""
				insert into provider_skills (id, market_id, provider_id, skill_code, category_code, certification_level,
				    recorded_by_type, recorded_at, version, created_at, updated_at)
				values (:id, :market, :provider, :skill, :category, 'level-1', 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", providerId)
			.param("skill", "test-" + categoryCode)
			.param("category", categoryCode)
			.param("now", java.sql.Timestamp.from(NOW))
			.update();
		this.jdbc.sql("""
				insert into provider_category_activations (id, market_id, provider_id, category_code, active,
				    activated_by_type, activated_at, version, created_at, updated_at)
				values (:id, :market, :provider, :category, true, 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", providerId)
			.param("category", categoryCode)
			.param("now", java.sql.Timestamp.from(NOW))
			.update();
	}

	/** Removes the provider's training completion, as training withdrawing it would. */
	private void withdrawTraining(UUID providerId) {
		this.jdbc.sql("delete from training_completions where provider_id = :provider")
			.param("provider", providerId)
			.update();
	}

	private void assertRefused(UUID providerId, String code) {
		assertThatExceptionOfType(InvalidAssignmentInputException.class).isThrownBy(() -> offer(providerId))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidAssignmentInputException.InputError::code)
				.contains("provider_not_assignable", code));
	}

	private AssignmentView offer(UUID providerId) {
		return create(providerId, AssignmentMode.OFFER);
	}

	private AssignmentView create(UUID providerId, AssignmentMode mode) {
		return create(providerId, this.occurrence, mode);
	}

	private AssignmentView offer(UUID providerId, UUID occurrenceId) {
		return create(providerId, occurrenceId, AssignmentMode.OFFER);
	}

	private AssignmentView create(UUID providerId, UUID occurrenceId, AssignmentMode mode) {
		long lockVersion = inMarket(() -> this.staffing.get(occurrenceId)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(occurrenceId, lockVersion, occurrenceId,
				providerId, mode, null, null, false, null), UuidV7.next(), "test-key-" + UuidV7.next(),
				"/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	private AssignmentStatus status(UUID assignmentId) {
		return inMarket(() -> this.assignments.get(assignmentId)).status();
	}

	private List<StaffingAttention> slotAttention() {
		return inMarket(() -> this.staffing.get(this.occurrence)).slots()
			.stream()
			.flatMap(slot -> slot.attention().stream())
			.toList();
	}

	private List<String> accessEntries(UUID assignmentId) {
		return this.jdbc.sql("""
				select accessor_type || ' ' || accessor_id || ' ' || basis_kind || ' ' || customer_id || ' '
				    || array_to_string(sections, ',') || ' ' || operation_id
				from sensitive_details_accesses where record_id = :id order by occurred_at, id""")
			.param("id", assignmentId)
			.query(String.class)
			.list();
	}

	private static List<CandidateBlockerCode> blockers(CandidateSearchView result, UUID providerId) {
		return result.notAssignable()
			.stream()
			.filter(candidate -> candidate.providerId().equals(providerId))
			.findFirst()
			.orElseThrow(() -> new AssertionError("not in notAssignable: " + providerId))
			.blockers()
			.stream()
			.map(CandidateSearchView.Blocker::code)
			.toList();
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
