package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.AssignmentTestAccess;
import com.homeservice.api.assignment.SafeguardingClearanceSource;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Safeguarding clearances and meet-and-greets against the real database (Plan P1.S1; support.yaml
 * CLEARANCE, MEET-AND-GREET, Q3, Q6): a provider is cleared only with every requirement, a check
 * older than 12 months is due again, an unvetted or untrained provider never meets the household,
 * the officer never decides what they recorded or conducted, only the officer arranges one after a
 * revocation, and staff notes are shown only with their permission, each read logged. Fake data only.
 */
@IntegrationTest
class MeetAndGreetIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	MeetAndGreetService meetAndGreets;

	@Autowired
	SafeguardingClearances clearances;

	@Autowired
	AgreementService agreements;

	@Autowired
	JdbcClient jdbc;

	AssignmentTestAccess assignment;

	SafeguardingTestData safeguarding;

	IdentityTestData identity;

	String care;

	UUID household;

	UUID agreement;

	UUID provider;

	Actor recorder;

	Actor officer;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.assignment = new AssignmentTestAccess(this.context);
		this.safeguarding = new SafeguardingTestData(this.context);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.care = this.assignment.enhancedService(NOW);
		this.household = UuidV7.next();
		UUID occurrence = this.assignment.occurrence(this.care, this.household, LocalDate.of(2033, 5, 3),
				LocalTime.of(10, 0), Duration.ofHours(2), "Example");
		this.agreement = inMarket(() -> this.agreements.occurrence(occurrence)).agreementId();
		this.provider = this.assignment.providerAtBole("Near", 0, NOW);
		this.recorder = Actor.staff(UuidV7.next().toString());
		this.officer = Actor.staff(UuidV7.next().toString());
	}

	@AfterEach
	void tearDown() {
		this.safeguarding.deleteAll();
		this.assignment.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void aProviderIsClearedOnlyWithEveryRequirement() {
		this.assignment.passEnhancedChecks(List.of(this.provider), NOW);

		assertThat(clearance().met()).isFalse();
		assertThat(item(clearance(), "safeguarding-training").reason())
			.isEqualTo(SafeguardingClearanceReason.TRAINING_NOT_COMPLETED);
		assertThat(item(clearance(), "meet-and-greet").reason())
			.isEqualTo(SafeguardingClearanceReason.MEET_AND_GREET_NOT_APPROVED);

		this.safeguarding.completeTraining(this.provider, NOW);
		MeetAndGreetView approved = this.safeguarding.approved(this.provider, this.agreement, this.recorder,
				this.officer);

		SafeguardingClearanceView cleared = clearance();
		assertThat(cleared.met()).isTrue();
		assertThat(cleared.requirementsConfigured()).isTrue();
		assertThat(item(cleared, "meet-and-greet").meetAndGreetId()).isEqualTo(approved.id());
		assertThat(item(cleared, "police-clearance").validUntil())
			.as("12 months from the day it was recorded, the day before included (Q3)")
			.isEqualTo(LocalDate.of(2034, 5, 1));
		// Another household, or no household, is not cleared by it (Q5).
		assertThat(inMarket(() -> this.clearances.check(this.provider, this.care, UuidV7.next())).met()).isFalse();
		assertThat(item(inMarket(() -> this.clearances.check(this.provider, this.care, null)), "meet-and-greet")
			.status()).isEqualTo(SafeguardingItemStatus.NOT_EVALUATED);
	}

	@Test
	void aPoliceClearanceRecordedMoreThanTwelveMonthsAgoIsDueAgain() {
		Instant longAgo = LocalDate.of(2032, 5, 1).atStartOfDay(ADDIS_ABABA).toInstant();
		this.assignment.passEnhancedChecks(List.of(this.provider), longAgo);
		this.safeguarding.completeTraining(this.provider, NOW);

		SafeguardingClearanceView due = clearance();

		assertThat(item(due, "police-clearance").reason()).isEqualTo(SafeguardingClearanceReason.REVERIFICATION_DUE);
		assertThat(item(due, "health-check").reason()).isEqualTo(SafeguardingClearanceReason.REVERIFICATION_DUE);
		assertThat(item(due, "safeguarding-training").status()).isEqualTo(SafeguardingItemStatus.MET);
		// Recorded on 1 May 2032: it holds up to 30 April 2033 and lapses on 1 May.
		this.clock.fixAt(LocalDate.of(2033, 4, 30).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		assertThat(item(clearance(), "police-clearance").status()).isEqualTo(SafeguardingItemStatus.MET);
	}

	@Test
	void anUntrainedProviderNeverMeetsTheHousehold() {
		this.assignment.passEnhancedChecks(List.of(this.provider), NOW);

		assertThatExceptionOfType(InvalidSafeguardingInputException.class)
			.isThrownBy(() -> this.safeguarding.scheduled(this.provider, this.agreement, this.recorder))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidSafeguardingInputException.InputError::code)
				.containsExactly("provider_not_cleared"));
	}

	@Test
	void theOfficerNeverDecidesWhatTheyRecordedOrConducted() {
		clearForMeetAndGreet();
		MeetAndGreetView held = this.safeguarding.awaitingApproval(this.provider, this.agreement, this.recorder);
		MeetAndGreetView other = MarketScope.call(SafeguardingTestData.ETHIOPIA, () -> this.meetAndGreets
			.get(this.recorder, held.id(), false));
		assertThat(other.outcome().conductedBy().toString()).isEqualTo(this.recorder.id());

		assertThatExceptionOfType(AccessNotPermittedException.class).as("the recorder, who also conducted it")
			.isThrownBy(() -> decide(this.recorder, held, SafeguardingDecision.APPROVE));

		MeetAndGreetView approved = decide(this.officer, held, SafeguardingDecision.APPROVE);
		assertThat(approved.status()).isEqualTo(MeetAndGreetStatus.APPROVED);
		assertThat(approved.decision().decided().staffId().toString()).isEqualTo(this.officer.id());
		assertThat(approved.history()).extracting(MeetAndGreetView.StatusChange::to)
			.containsExactly("SCHEDULED", "AWAITING_APPROVAL", "APPROVED");
	}

	@Test
	void theOneWhoConductedItCannotDecideItEither() {
		clearForMeetAndGreet();
		MeetAndGreetView scheduled = this.safeguarding.scheduled(this.provider, this.agreement, this.recorder);
		UUID conductor = UuidV7.next();
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));
		MeetAndGreetView held = inMarket(() -> this.meetAndGreets.recordOutcome(this.recorder, scheduled.id(),
				scheduled.lockVersion(), MeetAndGreetResult.SUITABLE, scheduled.scheduledStart(),
				MeetAndGreetMode.IN_PERSON, conductor, null));

		assertThatExceptionOfType(AccessNotPermittedException.class)
			.isThrownBy(() -> decide(Actor.staff(conductor.toString()), held, SafeguardingDecision.REJECT));
		assertThat(decide(this.officer, held, SafeguardingDecision.REJECT).status())
			.isEqualTo(MeetAndGreetStatus.REJECTED);
	}

	@Test
	void afterARevocationOnlyTheOfficerArrangesAnother() {
		clearForMeetAndGreet();
		MeetAndGreetView approved = this.safeguarding.approved(this.provider, this.agreement, this.recorder,
				this.officer);
		MeetAndGreetView revoked = inMarket(() -> this.meetAndGreets.revoke(this.officer, approved.id(),
				approved.lockVersion(), MeetAndGreetRevocationReason.SAFEGUARDING_CONCERN, "Example concern note"));
		assertThat(revoked.status()).isEqualTo(MeetAndGreetStatus.REVOKED);
		assertThat(clearance().met()).as("the requirement is no longer met").isFalse();
		UUID manager = this.identity.staffUser("test-sg-manager-" + UuidV7.next(), List.of("ET"),
				SafeguardingPermissions.MANAGE_MEET_AND_GREETS.code(), SafeguardingPermissions.VIEW.code());
		UUID officerUser = this.identity.staffUser("test-sg-officer-" + UuidV7.next(), List.of("ET"),
				SafeguardingPermissions.APPROVE.code(), SafeguardingPermissions.VIEW.code());

		assertThatExceptionOfType(AccessNotPermittedException.class).isThrownBy(
				() -> asStaff(manager, () -> this.safeguarding.scheduled(this.provider, this.agreement,
						Actor.staff(manager.toString()))));

		MeetAndGreetView again = asStaff(officerUser, () -> this.safeguarding.scheduled(this.provider,
				this.agreement, Actor.staff(officerUser.toString())));
		assertThat(again.status()).isEqualTo(MeetAndGreetStatus.SCHEDULED);
	}

	@Test
	void aSecondOpenMeetAndGreetWithTheHouseholdIsAConflict() {
		clearForMeetAndGreet();
		this.safeguarding.scheduled(this.provider, this.agreement, this.recorder);

		assertThatExceptionOfType(SafeguardingStateConflictException.class)
			.isThrownBy(() -> this.safeguarding.scheduled(this.provider, this.agreement, this.officer));
	}

	@Test
	void theSameKeyAnswersAgainAndAnotherBodyIsRefused() {
		clearForMeetAndGreet();
		Instant start = NOW.plus(Duration.ofHours(1));
		MeetAndGreetView.Schedule input = new MeetAndGreetView.Schedule(this.provider, null, this.agreement,
				MeetAndGreetMode.VIDEO, start, start.plus(Duration.ofMinutes(30)), null);
		String key = "test-key-" + UuidV7.next();
		MeetAndGreetView first = inMarket(() -> this.meetAndGreets.schedule(this.recorder, key, input));
		this.safeguarding.track(first.id());

		assertThat(inMarket(() -> this.meetAndGreets.schedule(this.recorder, key, input)).id()).isEqualTo(first.id());
		MeetAndGreetView.Schedule other = new MeetAndGreetView.Schedule(this.provider, null, this.agreement,
				MeetAndGreetMode.IN_PERSON, start, start.plus(Duration.ofMinutes(30)), null);
		assertThatExceptionOfType(SafeguardingIdempotencyKeyReusedException.class)
			.isThrownBy(() -> inMarket(() -> this.meetAndGreets.schedule(this.recorder, key, other)));
	}

	@Test
	void staffNotesAreShownOnlyWhenAskedForAndEachReadIsLogged() {
		clearForMeetAndGreet();
		MeetAndGreetView approved = this.safeguarding.approved(this.provider, this.agreement, this.recorder,
				this.officer);
		MeetAndGreetView revoked = inMarket(() -> this.meetAndGreets.revoke(this.officer, approved.id(),
				approved.lockVersion(), MeetAndGreetRevocationReason.OTHER, "Example note"));
		assertThat(revoked.revocation().revoked().noteId()).isNotNull();
		assertThat(this.safeguarding.accesses(approved.id())).isZero();

		MeetAndGreetView withoutNotes = inMarket(() -> this.meetAndGreets.get(this.recorder, approved.id(), false));
		assertThat(withoutNotes.notes()).isNull();
		assertThat(this.safeguarding.accesses(approved.id())).as("nothing shown, nothing logged").isZero();

		MeetAndGreetView withNotes = inMarket(() -> this.meetAndGreets.get(this.recorder, approved.id(), true));
		assertThat(withNotes.notes()).extracting(MeetAndGreetView.StaffNote::text).containsExactly("Example note");
		assertThat(this.safeguarding.accesses(approved.id())).isEqualTo(1);
	}

	@Test
	void anApprovalInOneCategoryDoesNotClearTheHouseholdInAnother() {
		clearForMeetAndGreet();
		this.safeguarding.approved(this.provider, this.agreement, this.recorder, this.officer);
		String childcare = this.assignment.enhancedService(NOW, "childcare");

		assertThat(clearance().met()).as("cleared in the category of the approval").isTrue();
		SafeguardingClearanceView other = inMarket(() -> this.clearances.check(this.provider, childcare,
				this.household));
		assertThat(other.met()).isFalse();
		assertThat(item(other, "meet-and-greet").reason())
			.isEqualTo(SafeguardingClearanceReason.MEET_AND_GREET_NOT_APPROVED);
	}

	@Test
	void theFirstMeetAndGreetForAChildcarePlacementIsInPerson() {
		clearForMeetAndGreet();
		activate(this.provider, "childcare");
		UUID placement = agreementFor(this.assignment.enhancedService(NOW, "childcare"));
		placement(placement);

		assertThatExceptionOfType(InvalidSafeguardingInputException.class)
			.isThrownBy(() -> this.safeguarding.scheduled(this.provider, placement, this.recorder))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidSafeguardingInputException.InputError::code)
				.containsExactly("in_person_required"));
		Instant start = NOW.plus(Duration.ofHours(1));
		MeetAndGreetView inPerson = inMarket(() -> this.meetAndGreets.schedule(this.recorder,
				"test-key-" + UuidV7.next(), new MeetAndGreetView.Schedule(this.provider, null, placement,
						MeetAndGreetMode.IN_PERSON, start, start.plus(Duration.ofMinutes(30)), null)));
		this.safeguarding.track(inPerson.id());
		assertThat(inPerson.status()).isEqualTo(MeetAndGreetStatus.SCHEDULED);
	}

	@Test
	void onlyAnInPersonApprovalClearsAProviderForAChildcarePlacement() {
		String childcare = this.assignment.enhancedService(NOW, "childcare");
		UUID oneTimeVisit = agreementFor(childcare);
		UUID byVideo = this.provider;
		UUID inPerson = this.assignment.providerAtBole("Other", 50, NOW);
		for (UUID id : List.of(byVideo, inPerson)) {
			this.assignment.passEnhancedChecks(List.of(id), NOW);
			this.safeguarding.completeTraining(id, NOW);
			activate(id, "childcare");
		}
		this.safeguarding.approved(byVideo, oneTimeVisit, this.recorder, this.officer, MeetAndGreetMode.VIDEO);
		this.safeguarding.approved(inPerson, oneTimeVisit, this.recorder, this.officer, MeetAndGreetMode.IN_PERSON);

		assertThat(verdicts(childcare, false, byVideo, inPerson)).as("a visit: either mode clears")
			.containsEntry(byVideo, SafeguardingClearanceSource.Verdict.CLEARED)
			.containsEntry(inPerson, SafeguardingClearanceSource.Verdict.CLEARED);
		assertThat(verdicts(childcare, true, byVideo, inPerson))
			.as("a later placement: the video approval never clears, the in-person one from the visit does")
			.containsEntry(byVideo, SafeguardingClearanceSource.Verdict.MEET_AND_GREET_NOT_RECORDED)
			.containsEntry(inPerson, SafeguardingClearanceSource.Verdict.CLEARED);
	}

	@Test
	void theOutcomeReadsThePlacementAgainFromTheAgreement() {
		clearForMeetAndGreet();
		activate(this.provider, "childcare");
		UUID agreementId = agreementFor(this.assignment.enhancedService(NOW, "childcare"));
		MeetAndGreetView scheduled = this.safeguarding.scheduled(this.provider, agreementId, this.recorder);
		placement(agreementId);
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));

		assertThatExceptionOfType(InvalidSafeguardingInputException.class)
			.isThrownBy(() -> inMarket(() -> this.meetAndGreets.recordOutcome(this.recorder, scheduled.id(),
					scheduled.lockVersion(), MeetAndGreetResult.SUITABLE, scheduled.scheduledStart(),
					MeetAndGreetMode.VIDEO, UUID.fromString(this.recorder.id()), null)))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidSafeguardingInputException.InputError::code)
				.containsExactly("in_person_required"));
	}

	@Test
	void aStandardServiceNeedsNoMeetAndGreet() {
		clearForMeetAndGreet();
		UUID occurrence = this.assignment.occurrence(LocalDate.of(2033, 5, 3), LocalTime.of(10, 0),
				Duration.ofHours(2), "Example");
		UUID standard = inMarket(() -> this.agreements.occurrence(occurrence)).agreementId();

		assertThatExceptionOfType(InvalidSafeguardingInputException.class)
			.isThrownBy(() -> this.safeguarding.scheduled(this.provider, standard, this.recorder))
			.satisfies(ex -> assertThat(ex.errors()).extracting(InvalidSafeguardingInputException.InputError::code)
				.containsExactly("meet_and_greet_not_required"));
	}

	private java.util.Map<UUID, SafeguardingClearanceSource.Verdict> verdicts(String serviceCode, boolean forPlacement,
			UUID... providerIds) {
		return inMarket(() -> this.clearances.verdicts(serviceCode, "enhanced-safeguarding", this.household,
				forPlacement, List.of(providerIds)));
	}

	/** A one-time order of this service for the household, and its agreement's ID. */
	private UUID agreementFor(String serviceCode) {
		UUID occurrence = this.assignment.occurrence(serviceCode, this.household, LocalDate.of(2033, 5, 3),
				LocalTime.of(14, 0), Duration.ofHours(2), "Example");
		return inMarket(() -> this.agreements.occurrence(occurrence)).agreementId();
	}

	/** Makes the agreement a placement, as a placement booking would have (test setup only). */
	private void placement(UUID agreementId) {
		this.jdbc.sql("update agreements set kind = 'PLACEMENT' where id = :id").param("id", agreementId).update();
	}

	/** Activates the provider in the category with a skill of it, as provider onboarding would. */
	private void activate(UUID providerId, String categoryCode) {
		this.jdbc.sql("""
				insert into provider_skills (id, market_id, provider_id, skill_code, category_code, certification_level,
				    recorded_by_type, recorded_at, version, created_at, updated_at)
				values (:id, :market, :provider, :skill, :category, 'level-1', 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", SafeguardingTestData.ETHIOPIA)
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
			.param("market", SafeguardingTestData.ETHIOPIA)
			.param("provider", providerId)
			.param("category", categoryCode)
			.param("now", java.sql.Timestamp.from(NOW))
			.update();
	}

	private void clearForMeetAndGreet() {
		this.assignment.passEnhancedChecks(List.of(this.provider), NOW);
		this.safeguarding.completeTraining(this.provider, NOW);
	}

	private MeetAndGreetView decide(Actor staff, MeetAndGreetView held, SafeguardingDecision decision) {
		return inMarket(() -> this.meetAndGreets.decide(staff, held.id(), held.lockVersion(), decision, null));
	}

	private SafeguardingClearanceView clearance() {
		return inMarket(() -> this.clearances.check(this.provider, this.care, this.household));
	}

	private static SafeguardingClearanceView.Item item(SafeguardingClearanceView clearance, String code) {
		return clearance.items().stream().filter(item -> item.code().equals(code)).findFirst().orElseThrow();
	}

	private <T> T asStaff(UUID staffUserId, Supplier<T> work) {
		return this.identity.asStaff(staffUserId, "ET", this.clock.instant(), work);
	}

	private static <T> T inMarket(Supplier<T> work) {
		return MarketScope.call(SafeguardingTestData.ETHIOPIA, work::get);
	}

}
