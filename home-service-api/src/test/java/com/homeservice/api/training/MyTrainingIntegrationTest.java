package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.FAILING;
import static com.homeservice.api.training.TrainingFixtures.PASSING;
import static com.homeservice.api.training.TrainingFixtures.UGANDA;
import static com.homeservice.api.training.TrainingFixtures.answer;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.submission;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;

import tools.jackson.databind.json.JsonMapper;

/**
 * The provider app's academy through {@link MyTrainingService}, against the database: quiz
 * attempts issued and graded by the server, without ever showing the answer key; one open attempt
 * per module; idempotent issue and submission; expiry by the server's clock and by the timer; the
 * retake and offline rules of the market's illustrative settings (Q3, Q4); module completions; and
 * lesson views. All names and texts are fake.
 */
@IntegrationTest
@RecordApplicationEvents
class MyTrainingIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	/** The seeded, illustrative quizAttemptExpiryHours. */
	static final Duration EXPIRY = Duration.ofHours(336);

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	@Autowired
	JsonMapper json;

	@Autowired
	TrainingCompletions completions;

	TrainingFixtures fixtures;

	Provider provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
		this.provider = this.fixtures.provider();
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- Answer keys ---

	@Test
	void theAnswerKeyNeverReachesTheProvider() {
		TrainingModuleView module = this.fixtures.published(true, false);

		String content = this.json.writeValueAsString(my(() -> this.fixtures.my.module(account(), module.id(), "en")));
		String pack = this.json
			.writeValueAsString(my(() -> this.fixtures.my.download(account(), module.id(), 1, "am")));
		String list = this.json.writeValueAsString(my(() -> this.fixtures.my.modules(account(), null)));
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		String graded = this.json.writeValueAsString(this.fixtures.submit(this.provider, attempt.attemptId(), PASSING));

		assertThat(content).contains("\"questions\"", "\"options\"", "\"q-2\"").doesNotContain("\"correct\"");
		assertThat(pack).contains("\"options\"").doesNotContain("\"correct\"");
		assertThat(list).doesNotContain("\"correct\"");
		// Q9: the outcome only, never how many answers were correct.
		assertThat(graded).contains("\"outcome\":\"PASSED\"").doesNotContain("correctCount", "\"correct\"");
	}

	// --- Issuing ---

	@Test
	void anAttemptIsIssuedForTheCurrentVersionWithItsExpiryTimer() {
		TrainingModuleView module = this.fixtures.published(true, false);

		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);

		assertThat(attempt.status()).isEqualTo(QuizAttemptStatus.ISSUED);
		assertThat(attempt.version()).isEqualTo(1);
		assertThat(attempt.issuedAt()).isEqualTo(NOW);
		assertThat(attempt.expiresAt()).isEqualTo(NOW.plus(EXPIRY));
		assertThat(attempt.result()).isNull();
		List<Timer> timers = this.fixtures.timersOf(attempt.attemptId());
		assertThat(timers).singleElement().satisfies(timer -> {
			assertThat(timer.action()).isEqualTo(QuizAttemptExpiry.ACTION);
			assertThat(timer.dueAt()).isEqualTo(attempt.expiresAt());
			assertThat(timer.status()).isEqualTo(TimerStatus.SCHEDULED);
		});
	}

	@Test
	void aProviderHasAtMostOneOpenAttemptPerModule() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView open = this.fixtures.issue(this.provider, module.id(), 1);

		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.issue(this.provider, module.id(), 1));

		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.ATTEMPT_OPEN);
		assertThat(refusal.getBody().getProperties()).containsEntry("openAttemptId", open.attemptId().toString());
		// Another provider is not affected.
		Provider other = this.fixtures.provider();
		assertThat(this.fixtures.issue(other, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	@Test
	void aRetryWithTheSameIdempotencyKeyReturnsTheSameAttempt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		String key = TrainingFixtures.idempotencyKey();

		MyQuizAttemptView first = my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key));
		MyQuizAttemptView again = my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key));

		assertThat(again).isEqualTo(first);
		assertThat(this.fixtures.count("training_quiz_attempts", Map.of("provider_id", this.provider.id())))
			.isEqualTo(1);
		// The same key for another request is refused, and changes nothing.
		TrainingModuleView other = this.fixtures.published(true, false);
		assertThatThrownBy(() -> my(() -> this.fixtures.my.issueAttempt(account(), other.id(), 1, key)))
			.isInstanceOf(TrainingIdempotencyKeyReusedException.class);
		// Another provider's identical key is theirs.
		Provider second = this.fixtures.provider();
		assertThat(inEthiopia(() -> this.fixtures.my.issueAttempt(second.account(), module.id(), 1, key)).attemptId())
			.isNotEqualTo(first.attemptId());
	}

	@Test
	void aRefusedRequestsKeyGetsTheRefusalAgainAndCannotBeUsedForAnotherRequest() {
		TrainingModuleView module = this.fixtures.published(true, false);
		TrainingModuleView other = this.fixtures.published(true, false);
		MyQuizAttemptView open = this.fixtures.issue(this.provider, module.id(), 1);
		String key = TrainingFixtures.idempotencyKey();
		QuizConflictException refused = catchThrowableOfType(QuizConflictException.class,
				() -> my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key)));
		assertThat(refused.kind()).isEqualTo(QuizConflictException.Kind.ATTEMPT_OPEN);

		// The key keeps the refusal: another request with it is refused, and issues nothing.
		assertThatThrownBy(() -> my(() -> this.fixtures.my.issueAttempt(account(), other.id(), 1, key)))
			.isInstanceOf(TrainingIdempotencyKeyReusedException.class);
		// Once the open attempt is submitted a new one could be issued, but the retry gets the first answer.
		this.fixtures.submit(this.provider, open.attemptId(), FAILING);
		TrainingRefusalReplayException replayed = catchThrowableOfType(TrainingRefusalReplayException.class,
				() -> my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key)));

		assertThat(replayed.getStatusCode().value()).isEqualTo(409);
		assertThat(replayed.getBody().getType()).isEqualTo(refused.getBody().getType());
		assertThat(replayed.getBody().getTitle()).isEqualTo(refused.getBody().getTitle());
		assertThat(replayed.getBody().getDetail()).isEqualTo(refused.getBody().getDetail());
		assertThat(replayed.getBody().getProperties()).containsEntry("openAttemptId", open.attemptId().toString());
		assertThat(this.fixtures.count("training_quiz_attempts", Map.of("provider_id", this.provider.id())))
			.isEqualTo(1);
		// A new key is decided afresh.
		assertThat(this.fixtures.issue(this.provider, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	@Test
	void expiredKeysAreDeletedByTheMarketsHourlyPurge() {
		TrainingModuleView module = this.fixtures.published(true, false);
		TrainingModuleView other = this.fixtures.published(true, false);
		this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));
		this.fixtures.issue(this.provider, other.id(), 1);
		// NOW is on the hour: the first key expires at NOW + 24 h, so its hour's purge is due an hour later.
		Instant due = NOW.plus(Duration.ofHours(25));
		Timer purge = inEthiopia(() -> this.fixtures.timers
			.findByTarget(TimerTarget.of(TrainingIdempotency.PURGE_TARGET_TYPE, TrainingFixtures.ETHIOPIA)))
			.stream()
			.filter(timer -> timer.dueAt().equals(due))
			.findFirst()
			.orElseThrow();
		assertThat(purge.action()).isEqualTo(TrainingIdempotency.PURGE_ACTION);

		this.clock.fixAt(due);
		this.fixtures.fire(purge);

		// The first key expired and is gone; the second expires at NOW + 26 h and stays.
		assertThat(this.fixtures.count("training_idempotency_keys", Map.of())).isEqualTo(1);
	}

	@Test
	void theHourlyPurgeDeletesOnlyItsOwnMarketsKeys() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.issue(this.provider, module.id(), 1);
		// Another market's key that expired long ago, as a Ugandan request would have left it.
		this.fixtures.jdbc.sql("""
				insert into training_idempotency_keys (id, market_id, operation, caller, idempotency_key, fingerprint,
				    fingerprint_key_id, result_id, created_at, expires_at)
				values (:id, :market, 'issueMyQuizAttempt', :caller, :key, :fingerprint, 'test-key-1', :result, :created,
				    :expires)
				""")
			.param("id", UuidV7.next())
			.param("market", TrainingFixtures.UGANDA)
			.param("caller", "PROVIDER:" + UuidV7.next())
			.param("key", TrainingFixtures.idempotencyKey())
			.param("fingerprint", new byte[32])
			.param("result", UuidV7.next())
			.param("created", java.sql.Timestamp.from(NOW.minus(Duration.ofHours(48))))
			.param("expires", java.sql.Timestamp.from(NOW.minus(Duration.ofHours(24))))
			.update();
		Instant due = NOW.plus(Duration.ofHours(25));
		Timer purge = inEthiopia(() -> this.fixtures.timers
			.findByTarget(TimerTarget.of(TrainingIdempotency.PURGE_TARGET_TYPE, TrainingFixtures.ETHIOPIA)))
			.getFirst();

		this.clock.fixAt(due);
		this.fixtures.fire(purge);

		assertThat(this.fixtures.count("training_idempotency_keys", Map.of("market_id", TrainingFixtures.ETHIOPIA)))
			.isZero();
		assertThat(this.fixtures.count("training_idempotency_keys", Map.of("market_id", TrainingFixtures.UGANDA)))
			.isEqualTo(1);
	}

	@Test
	void anAttemptIsGradedWithThePassMarkItWasIssuedWith() {
		this.fixtures.passMark(50);
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		// The market's pass mark changes, and a new version is published with it.
		this.fixtures.passMark(80);
		this.fixtures.republish(module.id());

		// One of two (50%) meets the attempt's pass mark of 50.
		MyQuizAttemptView graded = this.fixtures.submit(this.provider, attempt.attemptId(),
				submission("en", answer("q-1", "a"), answer("q-2", "a")));

		assertThat(graded.result().passMarkPercent()).isEqualTo(50);
		assertThat(graded.result().outcome()).isEqualTo(QuizOutcome.PASSED);
	}

	@Test
	void completionsAreReadOnlyInAMarket() {
		assertThatThrownBy(() -> this.completions.findCompleted(this.provider.id(), "test-module"))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.completions.moduleCode(UuidV7.next()))
			.isInstanceOf(MarketScopeRequiredException.class);
	}


	@Test
	void anIdempotencyKeyIsForgottenAfterItsRetention() {
		TrainingModuleView module = this.fixtures.published(true, false);
		String key = TrainingFixtures.idempotencyKey();
		MyQuizAttemptView first = my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key));
		this.fixtures.submit(this.provider, first.attemptId(), FAILING);
		this.clock.fixAt(NOW.plus(Duration.ofHours(25)));

		MyQuizAttemptView later = my(() -> this.fixtures.my.issueAttempt(account(), module.id(), 1, key));

		assertThat(later.attemptId()).isNotEqualTo(first.attemptId());
	}

	@Test
	void anAttemptPastItsExpiryIsExpiredWhenTheNextIsIssuedEvenBeforeItsTimerRuns() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView stale = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(stale.expiresAt());

		MyQuizAttemptView next = this.fixtures.issue(this.provider, module.id(), 1);

		assertThat(next.status()).isEqualTo(QuizAttemptStatus.ISSUED);
		assertThat(attempt(stale.attemptId()).status()).isEqualTo(QuizAttemptStatus.EXPIRED);
		assertThat(this.fixtures.timersOf(stale.attemptId())).singleElement()
			.satisfies(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));
	}

	@Test
	void theExpiryTimerExpiresAnAttemptThatWasNeverSubmitted() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		Timer timer = this.fixtures.timersOf(attempt.attemptId()).getFirst();
		this.clock.fixAt(attempt.expiresAt());

		this.fixtures.fire(timer);

		assertThat(attempt(attempt.attemptId()).status()).isEqualTo(QuizAttemptStatus.EXPIRED);
		// An EXPIRED attempt is not a FAILED one (Q4): no retake is used up and a new one is issued.
		assertThat(this.fixtures.issue(this.provider, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	@Test
	void theExpiryTimerLeavesASubmittedAttemptAlone() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		Timer timer = this.fixtures.timersOf(attempt.attemptId()).getFirst();
		this.fixtures.submit(this.provider, attempt.attemptId(), FAILING);
		this.clock.fixAt(attempt.expiresAt());

		this.fixtures.fire(timer);

		assertThat(attempt(attempt.attemptId()).status()).isEqualTo(QuizAttemptStatus.SUBMITTED);
		assertThat(this.fixtures.timersOf(attempt.attemptId()).getFirst().status()).isEqualTo(TimerStatus.CANCELLED);
	}

	@Test
	void noAttemptIsIssuedForAModuleThatCannotBeTaken() {
		TrainingModuleView draft = this.fixtures.draft(TrainingFixtures.uniqueCode("test-draft"), false);
		TrainingModuleView withoutQuiz = this.fixtures.published(false, true);
		TrainingModuleView retired = this.fixtures.published(true, false);
		this.fixtures.retire(retired.id());
		TrainingModuleView republished = this.fixtures.published(true, false);
		this.fixtures.republish(republished.id());

		assertThatThrownBy(() -> this.fixtures.issue(this.provider, draft.id(), 1))
			.isInstanceOf(TrainingModuleNotFoundException.class);
		assertThatThrownBy(() -> this.fixtures.issue(this.provider, UuidV7.next(), 1))
			.isInstanceOf(TrainingModuleNotFoundException.class);
		assertThatThrownBy(() -> this.fixtures.issue(this.provider, withoutQuiz.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> this.fixtures.issue(this.provider, retired.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> this.fixtures.issue(this.provider, republished.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThat(this.fixtures.issue(this.provider, republished.id(), 2).version()).isEqualTo(2);
	}

	@Test
	void aCountedPassBlocksAnotherAttempt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.fixtures.submit(this.provider, attempt.attemptId(), PASSING);

		assertThatThrownBy(() -> this.fixtures.issue(this.provider, module.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
	}

	@Test
	void aPassThatDoesNotCountBlocksNothingAndCompletesNothing() {
		// Q4's other placeholder: only answers received within the online window count.
		this.fixtures.settings(null, 0, false);
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(61)));

		MyQuizAttemptView late = this.fixtures.submit(this.provider, attempt.attemptId(), PASSING);

		assertThat(late.result()).isNotNull();
		assertThat(late.result().outcome()).isEqualTo(QuizOutcome.PASSED);
		assertThat(late.result().countsTowardCompletion()).isFalse();
		assertThat(this.fixtures.count("training_completions", Map.of("provider_id", this.provider.id()))).isZero();
		assertThat(this.fixtures.issue(this.provider, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	@Test
	void answersReceivedWithinTheOnlineWindowCount() {
		this.fixtures.settings(null, 0, false);
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(60)));

		MyQuizAttemptView inTime = this.fixtures.submit(this.provider, attempt.attemptId(), PASSING);

		assertThat(inTime.result().countsTowardCompletion()).isTrue();
	}

	/** Q3, decided, with the seeded settings: 3 retakes, then a 24-hour wait, then a new round. */
	@Test
	void afterThreeFailedRetakesTheNextAttemptWaitsADay() {
		TrainingModuleView module = this.fixtures.published(true, false);
		for (int attempt = 1; attempt <= 4; attempt++) {
			assertThat(progress(module.id()).quiz().attemptsRemaining()).isEqualTo(5 - attempt);
			this.fixtures.submit(this.provider, this.fixtures.issue(this.provider, module.id(), 1).attemptId(), FAILING);
		}
		Instant availableAt = NOW.plus(Duration.ofHours(24));

		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.issue(this.provider, module.id(), 1));

		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.RETAKE_NOT_ALLOWED);
		assertThat(refusal.getBody().getProperties()).containsEntry("availableAt", availableAt.toString());
		assertThat(progress(module.id()).quiz().attemptsRemaining()).isZero();
		assertThat(progress(module.id()).quiz().nextAttemptAvailableAt()).isEqualTo(availableAt);

		// After the wait a new round of four starts; a pass ends the counting.
		this.clock.fixAt(availableAt);
		assertThat(progress(module.id()).quiz().attemptsRemaining()).isEqualTo(4);
		MyQuizAttemptView fifth = this.fixtures.issue(this.provider, module.id(), 1);
		this.fixtures.submit(this.provider, fifth.attemptId(), FAILING);
		assertThat(progress(module.id()).quiz().attemptsRemaining()).isEqualTo(3);
		assertThat(progress(module.id()).quiz().nextAttemptAvailableAt()).isNull();
	}

	@Test
	void withoutALimitOrWithoutAWaitNothingIsRefused() {
		this.fixtures.settings(null, 24, true);
		TrainingModuleView module = this.fixtures.published(true, false);
		for (int attempt = 1; attempt <= 5; attempt++) {
			this.fixtures.submit(this.provider, this.fixtures.issue(this.provider, module.id(), 1).attemptId(), FAILING);
		}
		assertThat(progress(module.id()).quiz().attemptsRemaining()).isNull();
		this.fixtures.settings(1, 0, true);
		assertThat(this.fixtures.issue(this.provider, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	@Test
	void theRetakeWaitRunsFromAFailedAttemptsArrival() {
		this.fixtures.settings(0, 24, true);
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView failed = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(NOW.plus(Duration.ofHours(1)));
		this.fixtures.submit(this.provider, failed.attemptId(), FAILING);
		Instant availableAt = NOW.plus(Duration.ofHours(25));
		this.clock.fixAt(availableAt.minusSeconds(1));

		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.issue(this.provider, module.id(), 1));

		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.RETAKE_NOT_ALLOWED);
		assertThat(refusal.getBody().getProperties()).containsEntry("availableAt", availableAt.toString());
		assertThat(progress(module.id()).quiz().nextAttemptAvailableAt()).isEqualTo(availableAt);
		this.clock.fixAt(availableAt);
		assertThat(this.fixtures.issue(this.provider, module.id(), 1).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	// --- Submitting ---

	@Test
	void theServerGradesAllOrNothing() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);

		// q-2 needs exactly a and c: a alone is wrong, so one of two (50%) is below the pass mark.
		MyQuizAttemptView graded = this.fixtures.submit(this.provider, attempt.attemptId(),
				submission("am", answer("q-1", "a"), answer("q-2", "a")));

		assertThat(graded.status()).isEqualTo(QuizAttemptStatus.SUBMITTED);
		assertThat(graded.result().outcome()).isEqualTo(QuizOutcome.FAILED);
		assertThat(graded.result().language()).isEqualTo("am");
		assertThat(graded.result().questionCount()).isEqualTo(2);
		assertThat(graded.result().passMarkPercent()).isEqualTo(80);
		assertThat(graded.result().receivedAt()).isEqualTo(NOW);
		assertThat(this.fixtures.timersOf(attempt.attemptId()).getFirst().status()).isEqualTo(TimerStatus.CANCELLED);
	}

	/** Q9, decided: the lessons of the missed questions, never the score or which answers. */
	@Test
	void theProviderIsToldTheLessonsOfTheQuestionsTheyMissed() {
		TrainingModuleView module = this.fixtures.published(true, false);

		// Both questions are about lesson-1. q-1 wrong, q-2 right.
		MyQuizAttemptView first = this.fixtures.submit(this.provider,
				this.fixtures.issue(this.provider, module.id(), 1).attemptId(), FAILING);
		assertThat(first.result().missedLessonIds()).containsExactly("lesson-1");
		// Both wrong: lesson-1 is listed once.
		MyQuizAttemptView second = this.fixtures.submit(this.provider,
				this.fixtures.issue(this.provider, module.id(), 1).attemptId(),
				submission("en", answer("q-1", "b"), answer("q-2", "a")));
		assertThat(second.result().missedLessonIds()).containsExactly("lesson-1");
		// Only q-2 wrong: the same answer, so the provider is not told which question was wrong, nor the score.
		MyQuizAttemptView third = this.fixtures.submit(this.provider,
				this.fixtures.issue(this.provider, module.id(), 1).attemptId(),
				submission("en", answer("q-1", "a"), answer("q-2", "a")));
		assertThat(third.result().missedLessonIds()).containsExactly("lesson-1");
		assertThat(third.result().outcome()).isEqualTo(QuizOutcome.FAILED);
		// A question that names no lesson adds nothing.
		TrainingModuleContent content = TrainingFixtures.content(true, false);
		TrainingQuiz withoutLessons = new TrainingQuiz(Objects.requireNonNull(content.quiz())
			.questions()
			.stream()
			.map(question -> new QuizQuestion(question.id(), question.type(), question.prompts(), question.media(),
					question.options(), null))
			.toList());
		TrainingModuleView noLessons = this.fixtures.published(TrainingFixtures.uniqueCode("test-module"),
				new TrainingModuleContent(content.names(), content.summaries(), content.categoryCodes(),
						content.languages(), false, null, content.lessons(), withoutLessons));
		assertThat(this.fixtures.submit(this.provider, this.fixtures.issue(this.provider, noLessons.id(), 1).attemptId(),
				FAILING).result().missedLessonIds()).isEmpty();
		// The same lessons when the attempt is read again.
		assertThat(my(() -> this.fixtures.my.attempt(account(), first.attemptId())).result().missedLessonIds())
			.containsExactly("lesson-1");
		MyQuizAttemptView passed = this.fixtures.submit(this.provider,
				this.fixtures.issue(this.provider, module.id(), 1).attemptId(), PASSING);
		assertThat(passed.result().missedLessonIds()).isEmpty();
	}

	@Test
	void theSameAnswersAgainGetTheFirstResultAndOtherAnswersAreRefused() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		MyQuizAttemptView first = this.fixtures.submit(this.provider, attempt.attemptId(),
				new QuizSubmission("en", List.of(answer("q-1", "b"), answer("q-2", "a", "c")), NOW.minusSeconds(600),
						NOW.minusSeconds(60), true));
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));

		// The answers in another order, the options in another order, and other device claims.
		MyQuizAttemptView resent = this.fixtures.submit(this.provider, attempt.attemptId(),
				new QuizSubmission("en", List.of(answer("q-2", "c", "a"), answer("q-1", "b")), null, NOW, false));

		assertThat(resent).isEqualTo(first);
		assertThat(resent.result().receivedAt()).isEqualTo(NOW);
		assertThat(this.fixtures.jdbc.sql("select claimed_taken_offline from training_quiz_attempts where id = :id")
			.param("id", attempt.attemptId())
			.query(Boolean.class)
			.single()).isTrue();
		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.submit(this.provider, attempt.attemptId(), PASSING));
		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.ALREADY_SUBMITTED);
		QuizConflictException otherLanguage = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.submit(this.provider, attempt.attemptId(),
						submission("am", answer("q-1", "b"), answer("q-2", "a", "c"))));
		assertThat(otherLanguage.kind()).isEqualTo(QuizConflictException.Kind.ALREADY_SUBMITTED);
		assertThat(attempt(attempt.attemptId()).result().outcome()).isEqualTo(QuizOutcome.FAILED);
	}

	@Test
	void answersThatArriveAfterTheExpiryAreRefusedEvenBeforeTheTimerRuns() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(attempt.expiresAt());

		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.submit(this.provider, attempt.attemptId(), PASSING));

		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.ATTEMPT_CLOSED);
		assertThat(attempt(attempt.attemptId()).result()).isNull();
	}

	@Test
	void anExpiredAttemptIsClosed() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.clock.fixAt(attempt.expiresAt());
		this.fixtures.fire(this.fixtures.timersOf(attempt.attemptId()).getFirst());
		this.clock.fixAt(NOW);

		QuizConflictException refusal = catchThrowableOfType(QuizConflictException.class,
				() -> this.fixtures.submit(this.provider, attempt.attemptId(), PASSING));

		assertThat(refusal.kind()).isEqualTo(QuizConflictException.Kind.ATTEMPT_CLOSED);
	}

	@Test
	void answersThatDoNotFitTheVersionAreRefusedWithoutUsingUpTheAttempt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);

		assertThat(refusal(attempt, submission("en", answer("q-1", "a")))).containsExactly(
				new InputError("/answers", "answer_missing"));
		assertThat(refusal(attempt, submission("en", answer("q-1", "z"), answer("q-2", "a"))))
			.containsExactly(new InputError("/answers/0/optionIds/0", "unknown_option"));
		assertThat(refusal(attempt, submission("en", answer("q-1", "a", "b"), answer("q-2", "a"))))
			.containsExactly(new InputError("/answers/0/optionIds", "too_many_options"));
		assertThat(refusal(attempt,
				submission("en", answer("q-1", "a"), answer("q-2", "a"), answer("q-9", "a"))))
			.containsExactly(new InputError("/answers/2/questionId", "unknown_question"));
		assertThat(refusal(attempt,
				submission("en", answer("q-1", "a"), answer("q-2", "a"), answer("q-1", "b"))))
			.containsExactly(new InputError("/answers/2/questionId", "duplicate_answer"));
		assertThat(refusal(attempt, submission("om", answer("q-1", "a"), answer("q-2", "a"))))
			.containsExactly(new InputError("/language", "language_not_offered"));

		assertThat(this.fixtures.submit(this.provider, attempt.attemptId(), PASSING).result().outcome())
			.isEqualTo(QuizOutcome.PASSED);
	}

	@Test
	void anotherProvidersAttemptIsNotFound() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		Provider other = this.fixtures.provider();

		assertThatThrownBy(() -> this.fixtures.submit(other, attempt.attemptId(), PASSING))
			.isInstanceOf(QuizAttemptNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.my.attempt(other.account(), attempt.attemptId())))
			.isInstanceOf(QuizAttemptNotFoundException.class);
		assertThat(attempt(attempt.attemptId()).status()).isEqualTo(QuizAttemptStatus.ISSUED);
	}

	// --- Completions ---

	@Test
	void aCountedPassCompletesAModuleThatNeedsNoSignOff() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.events.clear();

		this.fixtures.submit(this.provider, attempt.attemptId(), PASSING);

		TrainingCompletionView completion = inEthiopia(
				() -> this.completions.findCompleted(this.provider.id(), module.code())).orElseThrow();
		assertThat(completion.status()).isEqualTo(TrainingCompletionStatus.COMPLETED);
		assertThat(completion.attemptId()).isEqualTo(attempt.attemptId());
		assertThat(completion.completedAt()).isEqualTo(NOW);
		assertThat(this.events.stream(TrainingModuleCompleted.class)).singleElement().satisfies(event -> {
			assertThat(event.providerId()).isEqualTo(this.provider.id());
			assertThat(event.moduleId()).isEqualTo(module.id());
			assertThat(event.completionId()).isEqualTo(completion.id());
			assertThat(event.marketId()).isEqualTo(TrainingFixtures.ETHIOPIA);
		});
		MyTrainingProgressView progress = progress(module.id());
		assertThat(progress.status()).isEqualTo(TrainingProgressStatus.COMPLETED);
		assertThat(progress.completedAt()).isEqualTo(NOW);
		assertThat(inEthiopia(() -> this.completions.moduleCode(module.id()))).contains(module.code());
		// Completions belong to their market.
		assertThat(MarketScope.call(UGANDA, () -> this.completions.findCompleted(this.provider.id(), module.code())))
			.isEmpty();
	}

	@Test
	void aFailIsNotACompletion() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.submit(this.provider, this.fixtures.issue(this.provider, module.id(), 1).attemptId(), FAILING);

		assertThat(inEthiopia(() -> this.completions.findCompleted(this.provider.id(), module.code()))).isEmpty();
		assertThat(progress(module.id()).status()).isEqualTo(TrainingProgressStatus.IN_PROGRESS);
		assertThat(progress(module.id()).quiz().latestOutcome()).isEqualTo(QuizOutcome.FAILED);
	}

	@Test
	void aModuleThatNeedsASignOffWaitsForItAfterThePass() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.events.clear();

		this.fixtures.submit(this.provider, this.fixtures.issue(this.provider, module.id(), 1).attemptId(), PASSING);

		assertThat(inEthiopia(() -> this.completions.findCompleted(this.provider.id(), module.code()))).isEmpty();
		assertThat(this.events.stream(TrainingModuleCompleted.class)).isEmpty();
		MyTrainingProgressView progress = progress(module.id());
		assertThat(progress.status()).isEqualTo(TrainingProgressStatus.AWAITING_SIGN_OFF);
		assertThat(progress.quiz().passed()).isTrue();
	}

	// --- Reading and lesson views ---

	@Test
	void progressStartsAtNotStarted() {
		TrainingModuleView module = this.fixtures.published(true, false);

		MyTrainingModuleSummaryView listed = my(() -> this.fixtures.my.modules(account(), null)).stream()
			.filter(item -> item.moduleId().equals(module.id()))
			.findFirst()
			.orElseThrow();

		assertThat(listed.progress().status()).isEqualTo(TrainingProgressStatus.NOT_STARTED);
		assertThat(listed.hasQuiz()).isTrue();
		assertThat(listed.lessonCount()).isEqualTo(2);
		assertThat(listed.currentVersion()).isEqualTo(1);
		assertThat(listed.downloadSizes()).extracting(MyTrainingModuleSummaryView.DownloadSize::language)
			.containsExactly("am", "en");
		assertThat(my(() -> this.fixtures.my.modules(account(), "no-such-category"))).isEmpty();
	}

	@Test
	void onlyPublishedModulesAreListed() {
		TrainingModuleView published = this.fixtures.published(true, false);
		TrainingModuleView draft = this.fixtures.draft(TrainingFixtures.uniqueCode("test-draft"), false);
		TrainingModuleView retired = this.fixtures.published(true, false);
		this.fixtures.retire(retired.id());

		assertThat(my(() -> this.fixtures.my.modules(account(), null))).extracting(MyTrainingModuleSummaryView::moduleId)
			.containsExactly(published.id());
		assertThatThrownBy(() -> my(() -> this.fixtures.my.module(account(), draft.id(), null)))
			.isInstanceOf(TrainingModuleNotFoundException.class);
		assertThatThrownBy(() -> my(() -> this.fixtures.my.module(account(), retired.id(), null)))
			.isInstanceOf(TrainingModuleNotFoundException.class);
		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> this.fixtures.my.module(account(), published.id(), null)))
			.isInstanceOf(TrainingProviderNotFoundException.class);
	}

	@Test
	void aModuleIsShownInTheLanguageAskedForOrTheProvidersOwn() {
		TrainingModuleView module = this.fixtures.published(true, false);

		// The provider speaks English (fixtures): that is the default.
		MyTrainingModuleView shown = my(() -> this.fixtures.my.module(account(), module.id(), null));
		MyTrainingModuleView amharic = my(() -> this.fixtures.my.module(account(), module.id(), "am"));

		assertThat(shown.content().language()).isEqualTo("en");
		assertThat(shown.content().title()).isEqualTo("Test module (en)");
		assertThat(shown.content().lessons().get(1).body()).isNull();
		assertThat(amharic.content().quiz().questions().getFirst().prompt()).isEqualTo("Test question one (am)");
		assertThat(amharic.languages()).containsExactly("am", "en");
		TrainingInvalidInputException refusal = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> my(() -> this.fixtures.my.module(account(), module.id(), "om")));
		assertThat(refusal.errors()).containsExactly(new InputError("/language", "language_not_offered"));
	}

	@Test
	void aRetiredModuleStaysReadableForAnOpenAttemptInItsVersion() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.fixtures.retire(module.id());

		assertThat(my(() -> this.fixtures.my.module(account(), module.id(), null)).content().version()).isEqualTo(1);
		assertThat(my(() -> this.fixtures.my.download(account(), module.id(), 1, "en")).content().version())
			.isEqualTo(1);
		assertThat(this.fixtures.submit(this.provider, attempt.attemptId(), PASSING).status())
			.isEqualTo(QuizAttemptStatus.SUBMITTED);
		assertThatThrownBy(() -> my(() -> this.fixtures.my.download(account(), module.id(), 1, "en")))
			.isInstanceOf(TrainingStateConflictException.class);
	}

	@Test
	void aDownloadIsOfTheCurrentVersionOrTheOpenAttemptsInALanguageOfIt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		MyQuizAttemptView attempt = this.fixtures.issue(this.provider, module.id(), 1);
		this.fixtures.republish(module.id());

		MyTrainingPackageView current = my(() -> this.fixtures.my.download(account(), module.id(), 2, "am"));
		MyTrainingPackageView old = my(() -> this.fixtures.my.download(account(), module.id(), 1, "en"));

		assertThat(current.content().version()).isEqualTo(2);
		assertThat(current.files()).isEmpty();
		assertThat(current.generatedAt()).isEqualTo(NOW);
		assertThat(old.content().version()).isEqualTo(1);
		this.fixtures.submit(this.provider, attempt.attemptId(), FAILING);
		assertThatThrownBy(() -> my(() -> this.fixtures.my.download(account(), module.id(), 1, "en")))
			.isInstanceOf(TrainingStateConflictException.class);
		TrainingInvalidInputException refusal = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> my(() -> this.fixtures.my.download(account(), module.id(), 2, "om")));
		assertThat(refusal.errors()).containsExactly(new InputError("/language", "language_not_offered"));
	}

	@Test
	void lessonViewsAreASetThatKeepsItsFirstRecord() {
		TrainingModuleView module = this.fixtures.published(true, false);
		Instant claimed = NOW.minusSeconds(3600);

		MyTrainingProgressView first = my(() -> this.fixtures.my.recordLessonViews(account(), module.id(), 1,
				List.of(new ViewedLesson("lesson-2", claimed), new ViewedLesson("lesson-2", null))));
		this.clock.fixAt(NOW.plusSeconds(60));
		MyTrainingProgressView again = my(() -> this.fixtures.my.recordLessonViews(account(), module.id(), 1,
				List.of(new ViewedLesson("lesson-1", null), new ViewedLesson("lesson-2", NOW))));

		assertThat(first.status()).isEqualTo(TrainingProgressStatus.IN_PROGRESS);
		assertThat(first.viewedLessonIds()).containsExactly("lesson-2");
		assertThat(again.viewedLessonIds()).containsExactly("lesson-2", "lesson-1");
		assertThat(this.fixtures.jdbc.sql("""
				select viewed_at from training_lesson_views where provider_id = :provider and lesson_id = 'lesson-2'
				""").param("provider", this.provider.id()).query(java.time.OffsetDateTime.class).single().toInstant()).isEqualTo(claimed);
	}

	@Test
	void lessonViewsMustNameLessonsOfAPublishedVersion() {
		TrainingModuleView module = this.fixtures.published(true, false);

		TrainingInvalidInputException lesson = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> my(() -> this.fixtures.my.recordLessonViews(account(), module.id(), 1,
						List.of(new ViewedLesson("lesson-1", null), new ViewedLesson("lesson-9", null)))));
		TrainingInvalidInputException version = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> my(() -> this.fixtures.my.recordLessonViews(account(), module.id(), 2,
						List.of(new ViewedLesson("lesson-1", null)))));

		assertThat(lesson.errors()).containsExactly(new InputError("/lessons/1/lessonId", "unknown_lesson"));
		assertThat(version.errors()).containsExactly(new InputError("/version", "unknown_version"));
		assertThat(this.fixtures.count("training_lesson_views", Map.of("provider_id", this.provider.id()))).isZero();
	}

	@Test
	void withoutAnOpenProviderRecordNothingIsFound() {
		TrainingModuleView module = this.fixtures.published(true, false);
		UUID stranger = UuidV7.next();

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.my.modules(stranger, null)))
			.isInstanceOf(TrainingProviderNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.my.issueAttempt(stranger, module.id(), 1, TrainingFixtures.idempotencyKey())))
			.isInstanceOf(TrainingProviderNotFoundException.class);
	}

	// --- Helpers ---

	private UUID account() {
		return this.provider.account();
	}

	private static <T> T my(java.util.function.Supplier<T> operation) {
		return inEthiopia(operation);
	}

	private MyQuizAttemptView attempt(UUID attemptId) {
		return inEthiopia(() -> this.fixtures.my.attempt(account(), attemptId));
	}

	private MyTrainingProgressView progress(UUID moduleId) {
		return inEthiopia(() -> this.fixtures.my.module(account(), moduleId, null)).progress();
	}

	private List<InputError> refusal(MyQuizAttemptView attempt, QuizSubmission submission) {
		return catchThrowableOfType(TrainingInvalidInputException.class,
				() -> this.fixtures.submit(this.provider, attempt.attemptId(), submission))
			.errors();
	}

}
