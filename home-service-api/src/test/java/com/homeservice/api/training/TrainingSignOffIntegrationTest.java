package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;

/**
 * Practical sign-offs, voidings and completions that rest on them (training.yaml "PRACTICAL
 * SIGN-OFF", "COMPLETIONS"), and the staff records (the sign-off queue, a provider's record and
 * attempts). All names and texts are fake.
 */
@IntegrationTest
@RecordApplicationEvents
class TrainingSignOffIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate TODAY = LocalDate.of(2027, 1, 10);

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	TrainingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aCompetentSignOffCompletesAModuleWithAQuizOnlyAfterThePassAndMayAwardALevel() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView passed = this.fixtures.pass(provider, module.id());
		assertThat(completions(provider)).isEmpty();
		assertThat(progress(provider, module).status()).isEqualTo(TrainingProgressStatus.AWAITING_SIGN_OFF);

		PracticalSignOffView notYet = this.fixtures.signOff(provider, module.id(), SignOffOutcome.NOT_YET_COMPETENT);
		assertThat(completions(provider)).isEmpty();
		assertThat(progress(provider, module).latestSignOff())
			.isEqualTo(new MyTrainingProgressView.SignOffSummary(SignOffOutcome.NOT_YET_COMPETENT, TODAY));

		PracticalSignOffView competent = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);

		assertThat(competent.status()).isEqualTo(PracticalSignOffStatus.RECORDED);
		assertThat(competent.trainer()).isEqualTo(TrainingActorView.staff(TrainingFixtures.STAFF_ID));
		assertThat(competent.moduleVersion()).isEqualTo(1);
		assertThat(notYet.id()).isNotEqualTo(competent.id());
		assertThat(completions(provider)).singleElement().satisfies(completion -> {
			assertThat(completion.get("attempt_id")).isEqualTo(passed.attemptId());
			assertThat(completion.get("sign_off_id")).isEqualTo(competent.id());
		});
		assertThat(progress(provider, module).status()).isEqualTo(TrainingProgressStatus.COMPLETED);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		// In the AuditLog, without the note.
		assertThat(this.fixtures.jdbc.sql("select details::text from audit_log where action = :action and target_id = :id")
			.param("action", TrainingSignOffService.SIGN_OFF_RECORDED_ACTION)
			.param("id", competent.id().toString())
			.query(String.class)
			.single()).contains("COMPETENT").doesNotContain("Test note");
	}

	@Test
	void aModuleWithoutAQuizIsCompletedByACompetentSignOffAlone() {
		TrainingModuleView module = this.fixtures.published(false, true);
		Provider provider = this.fixtures.provider();

		PracticalSignOffView competent = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);

		assertThat(completions(provider)).singleElement().satisfies(completion -> {
			assertThat(completion.get("attempt_id")).isNull();
			assertThat(completion.get("sign_off_id")).isEqualTo(competent.id());
		});
	}

	@Test
	void aSignOffIsRefusedBeforeAnythingIsWrittenAndTheRefusalIsKeptForItsKey() {
		TrainingModuleView noSignOff = this.fixtures.published(true, false);
		TrainingModuleView module = this.fixtures.published(true, true);
		Provider provider = this.fixtures.provider();

		assertThatThrownBy(() -> record(provider.id(), noSignOff.id(), TODAY, "key-no-sign-off-0001"))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> record(provider.id(), module.id(), TODAY.plusDays(1), "key-in-the-future-01"))
			.isInstanceOf(TrainingInvalidInputException.class)
			.satisfies(ex -> assertThat(ex.toString()).contains("in_future"));
		assertThatThrownBy(() -> record(UuidV7.next(), module.id(), TODAY, "key-unknown-provider"))
			.isInstanceOf(ProviderNotFoundException.class);
		assertThatThrownBy(() -> record(provider.id(), UuidV7.next(), TODAY, "key-unknown-module-1"))
			.isInstanceOf(TrainingModuleNotFoundException.class);
		TrainingModuleView retired = this.fixtures.retire(this.fixtures.published(true, true).id());
		assertThatThrownBy(() -> record(provider.id(), retired.id(), TODAY, "key-retired-module-1"))
			.isInstanceOf(TrainingStateConflictException.class);
		Provider closed = this.fixtures.provider();
		this.fixtures.jdbc.sql("update providers set status = 'APPLICATION_CLOSED' where id = :id")
			.param("id", closed.id())
			.update();
		assertThatThrownBy(() -> record(closed.id(), module.id(), TODAY, "key-closed-record-01"))
			.isInstanceOf(TrainingStateConflictException.class);

		assertThat(this.fixtures.count("training_practical_sign_offs", Map.of())).isZero();
		// The same key and request again: the same refusal, replayed.
		assertThatThrownBy(() -> record(provider.id(), module.id(), TODAY.plusDays(1), "key-in-the-future-01"))
			.isInstanceOf(TrainingRefusalReplayException.class);
		// The same key with another request.
		assertThatThrownBy(() -> record(provider.id(), module.id(), TODAY, "key-in-the-future-01"))
			.isInstanceOf(TrainingIdempotencyKeyReusedException.class);
		PracticalSignOffView first = record(provider.id(), module.id(), TODAY, "key-first-sign-off1");
		assertThat(record(provider.id(), module.id(), TODAY, "key-first-sign-off1").id()).isEqualTo(first.id());
		assertThat(this.fixtures.count("training_practical_sign_offs", Map.of())).isEqualTo(1);
	}

	@Test
	void voidingASignOffWithdrawsItsCompletionAndAnotherCompetentSignOffCompletesItAgain() {
		TrainingModuleView module = this.fixtures.published(false, true);
		Provider provider = this.fixtures.provider();
		PracticalSignOffView first = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		PracticalSignOffView second = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		UUID completionId = (UUID) completions(provider).getFirst().get("id");

		PracticalSignOffView voided = inEthiopia(
				() -> this.fixtures.signOffs.voidSignOff(provider.id(), first.id(), "Test reason", STAFF));

		assertThat(voided.status()).isEqualTo(PracticalSignOffStatus.VOIDED);
		assertThat(voided.voidedBy()).isEqualTo(TrainingActorView.staff(TrainingFixtures.STAFF_ID));
		assertThat(voided.voidedAt()).isEqualTo(NOW);
		assertThat(voided.voidReason()).isEqualTo("Test reason");
		assertThat(this.fixtures.statusOf("training_completions", completionId)).isEqualTo("WITHDRAWN");
		assertThat(this.events.stream(TrainingCompletionWithdrawn.class)
			.filter(event -> event.completionId().equals(completionId))
			.count()).isEqualTo(1);
		assertThat(completions(provider)).filteredOn(completion -> "COMPLETED".equals(completion.get("status")))
			.singleElement()
			.satisfies(completion -> assertThat(completion.get("sign_off_id")).isEqualTo(second.id()));
		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.signOffs.voidSignOff(provider.id(), first.id(), "Test reason", STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.signOffs.voidSignOff(this.fixtures.provider().id(), second.id(), "Test reason", STAFF)))
			.isInstanceOf(PracticalSignOffNotFoundException.class);
	}

	@Test
	void nothingIsVoidedWhileAnActiveAwardRestsOnItsCompletion() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView passed = this.fixtures.pass(provider, module.id());
		PracticalSignOffView competent = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();

		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.signOffs.voidSignOff(provider.id(), competent.id(), "Test reason", STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.signOffs.voidAttempt(provider.id(), passed.attemptId(), "Test reason", STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThat(this.fixtures.statusOf("training_practical_sign_offs", competent.id())).isEqualTo("RECORDED");
		assertThat(this.fixtures.statusOf("training_quiz_attempts", passed.attemptId())).isEqualTo("SUBMITTED");
		assertThat(completions(provider)).singleElement()
			.satisfies(completion -> assertThat(completion.get("status")).isEqualTo("COMPLETED"));

		// Revoke first, then the void goes through.
		inEthiopia(() -> this.fixtures.awards.revoke(award.id(), "Test reason", STAFF));
		inEthiopia(() -> this.fixtures.signOffs.voidSignOff(provider.id(), competent.id(), "Test reason", STAFF));
		assertThat(completions(provider)).singleElement()
			.satisfies(completion -> assertThat(completion.get("status")).isEqualTo("WITHDRAWN"));
	}

	/** Review of #117 (R1): a trainer's voiding must not undo a certifications manager's revocation. */
	@Test
	void aCompletionMadeAgainOnEvidenceFromBeforeARevocationDoesNotAwardTheLevelAgain() {
		TrainingModuleView module = this.fixtures.published(false, true);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		PracticalSignOffView first = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		this.clock.fixAt(NOW.plusSeconds(60));
		PracticalSignOffView second = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();
		this.clock.fixAt(NOW.plusSeconds(3600));
		inEthiopia(() -> this.fixtures.awards.revoke(award.id(), "Test reason", STAFF));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		this.clock.fixAt(NOW.plusSeconds(7200));
		inEthiopia(() -> this.fixtures.signOffs.voidSignOff(provider.id(), first.id(), "Test reason", STAFF));

		// The module is completed again on the second sign-off, at that sign-off's time, which is
		// before the revocation: no new award, and the level stays taken away.
		assertThat(completions(provider)).filteredOn(completion -> "COMPLETED".equals(completion.get("status")))
			.singleElement()
			.satisfies(completion -> assertThat(completion.get("sign_off_id")).isEqualTo(second.id()));
		assertThat(this.fixtures.awardsOf(provider.id()))
			.noneMatch(found -> found.status() == CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		// A new assessment after the revocation is new evidence, and earns the level again.
		this.clock.fixAt(NOW.plusSeconds(10800));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		inEthiopia(() -> this.fixtures.signOffs.voidSignOff(provider.id(), second.id(), "Test reason", STAFF));
		assertThat(this.fixtures.awardsOf(provider.id()))
			.anyMatch(found -> found.status() == CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	@Test
	void aVoidedAttemptNoLongerCountsAndItsCompletionIsWithdrawn() {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView passed = this.fixtures.pass(provider, module.id());
		assertThat(completions(provider)).hasSize(1);

		AdminQuizAttemptView voided = inEthiopia(
				() -> this.fixtures.signOffs.voidAttempt(provider.id(), passed.attemptId(), "Test reason", STAFF));

		assertThat(voided.status()).isEqualTo(QuizAttemptStatus.VOIDED);
		assertThat(voided.voidedBy()).isEqualTo(TrainingActorView.staff(TrainingFixtures.STAFF_ID));
		assertThat(voided.submission()).isNotNull();
		assertThat(completions(provider)).singleElement()
			.satisfies(completion -> assertThat(completion.get("status")).isEqualTo("WITHDRAWN"));
		// No longer a pass: the provider may take the quiz again.
		MyQuizAttemptView again = this.fixtures.issue(provider, module.id(), 1);
		assertThat(again.status()).isEqualTo(QuizAttemptStatus.ISSUED);

		// An ISSUED attempt: voided, and its expiry timer is no longer needed.
		inEthiopia(() -> this.fixtures.signOffs.voidAttempt(provider.id(), again.attemptId(), "Test reason", STAFF));
		assertThat(this.fixtures.timersOf(again.attemptId()))
			.allSatisfy(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));
		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.signOffs.voidAttempt(provider.id(), again.attemptId(), "Test reason", STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.signOffs.voidAttempt(this.fixtures.provider().id(),
				passed.attemptId(), "Test reason", STAFF)))
			.isInstanceOf(QuizAttemptNotFoundException.class);
		// The reason is kept on the attempt, never in the AuditLog.
		assertThat(this.fixtures.jdbc.sql("select details::text from audit_log where action = :action and target_id = :id")
			.param("action", TrainingSignOffService.ATTEMPT_VOIDED_ACTION)
			.param("id", passed.attemptId().toString())
			.query(String.class)
			.single()).doesNotContain("Test reason");
	}

	@Test
	void theQueueListsWhoWaitsOldestFirstUntilACompetentSignOff() {
		TrainingModuleView withQuiz = this.fixtures.published(true, true);
		TrainingModuleView withoutQuiz = this.fixtures.published(false, true);
		Provider early = this.fixtures.provider();
		this.fixtures.pass(early, withQuiz.id());
		this.clock.fixAt(NOW.plusSeconds(60));
		Provider viewer = this.fixtures.provider();
		inEthiopia(() -> this.fixtures.my.recordLessonViews(viewer.account(), withoutQuiz.id(), 1,
				List.of(new ViewedLesson("lesson-1", null))));
		this.clock.fixAt(NOW.plusSeconds(120));
		Provider closed = this.fixtures.provider();
		this.fixtures.pass(closed, withQuiz.id());
		this.fixtures.jdbc.sql("update providers set status = 'APPLICATION_CLOSED' where id = :id")
			.param("id", closed.id())
			.update();
		Provider failed = this.fixtures.provider();
		this.fixtures.submit(failed, this.fixtures.issue(failed, withQuiz.id(), 1).attemptId(), TrainingFixtures.FAILING);

		TrainingSignOffQueueView all = queue(null, null, 10);
		assertThat(all.items()).extracting(TrainingSignOffQueueView.Item::providerId)
			.containsExactly(early.id(), viewer.id());
		assertThat(all.items().getFirst().waitingSince()).isEqualTo(NOW);
		assertThat(all.items().getFirst().providerFullName()).isEqualTo("Test Provider Echo");
		assertThat(all.items().getLast().module().moduleId()).isEqualTo(withoutQuiz.id());
		assertThat(all.nextCursor()).isNull();

		TrainingSignOffQueueView first = queue(null, null, 1);
		assertThat(first.items()).extracting(TrainingSignOffQueueView.Item::providerId).containsExactly(early.id());
		assertThat(queue(null, first.nextCursor(), 1).items()).extracting(TrainingSignOffQueueView.Item::providerId)
			.containsExactly(viewer.id());
		assertThat(queue(withoutQuiz.id(), null, 10).items()).extracting(TrainingSignOffQueueView.Item::providerId)
			.containsExactly(viewer.id());
		assertThatThrownBy(() -> queue(null, "not-a-cursor", 1)).isInstanceOf(TrainingInvalidCursorException.class);

		this.fixtures.signOff(early, withQuiz.id(), SignOffOutcome.NOT_YET_COMPETENT);
		assertThat(queue(null, null, 10).items()).hasSize(2);
		this.fixtures.signOff(early, withQuiz.id(), SignOffOutcome.COMPETENT);
		assertThat(queue(null, null, 10).items()).extracting(TrainingSignOffQueueView.Item::providerId)
			.containsExactly(viewer.id());
	}

	@Test
	void theRecordAndTheAttemptListShowWhatStaffNeed() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView failedAttempt = this.fixtures.issue(provider, module.id(), 1);
		this.fixtures.submit(provider, failedAttempt.attemptId(), TrainingFixtures.FAILING);
		this.clock.fixAt(NOW.plusSeconds(60));
		MyQuizAttemptView passed = this.fixtures.pass(provider, module.id());
		PracticalSignOffView competent = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);

		ProviderTrainingRecordView record = inEthiopia(() -> this.fixtures.records.record(provider.id()));

		assertThat(record.provider().id()).isEqualTo(provider.id());
		assertThat(record.modules()).singleElement().satisfies(progress -> {
			assertThat(progress.status()).isEqualTo(TrainingProgressStatus.COMPLETED);
			assertThat(progress.attemptsSubmitted()).isEqualTo(2);
			assertThat(progress.latestOutcome()).isEqualTo(QuizOutcome.PASSED);
			assertThat(progress.latestSignOff()).isEqualTo(
					new ProviderTrainingRecordView.SignOffSummary(competent.id(), SignOffOutcome.COMPETENT, TODAY));
			assertThat(progress.completion()).isNotNull();
			assertThat(progress.completion().signOffId()).isEqualTo(competent.id());
		});
		assertThat(record.signOffs()).extracting(PracticalSignOffView::id).containsExactly(competent.id());
		assertThat(record.awards()).singleElement()
			.satisfies(award -> assertThat(award.levelCode()).isEqualTo("level-1"));
		assertThat(record.skills()).contains(new ProviderTrainingRecordView.SkillLevel(SKILL, "level-1"));
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.records.record(UuidV7.next())))
			.isInstanceOf(ProviderNotFoundException.class);

		AdminQuizAttemptView.Page page = inEthiopia(
				() -> this.fixtures.records.attempts(provider.id(), module.id(), null, 1));
		assertThat(page.items()).singleElement().satisfies(attempt -> {
			assertThat(attempt.id()).isEqualTo(passed.attemptId());
			assertThat(attempt.submission()).isNotNull();
			assertThat(attempt.submission().answers()).allSatisfy(answer -> assertThat(answer.correct()).isTrue());
		});
		AdminQuizAttemptView.Page next = inEthiopia(
				() -> this.fixtures.records.attempts(provider.id(), null, page.nextCursor(), 1));
		assertThat(next.items()).singleElement().satisfies(attempt -> {
			assertThat(attempt.id()).isEqualTo(failedAttempt.attemptId());
			assertThat(attempt.submission().outcome()).isEqualTo(QuizOutcome.FAILED);
			assertThat(attempt.submission().answers()).anySatisfy(answer -> assertThat(answer.correct()).isFalse());
		});
		assertThat(next.nextCursor()).isNull();
	}

	@Test
	void thePublishedServicesNeedAMarket() {
		UUID id = UuidV7.next();
		Actor staff = STAFF;
		assertThatThrownBy(() -> this.fixtures.records.queue(null, null, 1))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.records.record(id)).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.records.attempts(id, null, null, 1))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.signOffs.record(id, id, SignOffOutcome.COMPETENT, TODAY, null, staff,
				TrainingFixtures.idempotencyKey()))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.signOffs.voidSignOff(id, id, "Test reason", staff))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.signOffs.voidAttempt(id, id, "Test reason", staff))
			.isInstanceOf(MarketScopeRequiredException.class);
	}

	private PracticalSignOffView record(UUID providerId, UUID moduleId, LocalDate assessedOn, String key) {
		return inEthiopia(() -> this.fixtures.signOffs.record(providerId, moduleId, SignOffOutcome.COMPETENT,
				assessedOn, null, STAFF, key));
	}

	private TrainingSignOffQueueView queue(UUID moduleId, String cursor, int limit) {
		return inEthiopia(() -> this.fixtures.records.queue(moduleId, cursor, limit));
	}

	private MyTrainingProgressView progress(Provider provider, TrainingModuleView module) {
		return inEthiopia(() -> this.fixtures.my.module(provider.account(), module.id(), null)).progress();
	}

	private List<Map<String, Object>> completions(Provider provider) {
		return this.fixtures.jdbc
			.sql("select id, status, attempt_id, sign_off_id from training_completions where provider_id = :id "
					+ "order by completed_at, id")
			.param("id", provider.id())
			.query()
			.listOfRows();
	}

}
