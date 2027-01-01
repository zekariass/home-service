package com.homeservice.api.training;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.provider.ApplicationChannel;
import com.homeservice.api.provider.NewProvider;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.Timers;

/**
 * Training modules, providers and quiz submissions for tests, made through the published services
 * in Ethiopia, with obviously fake names, texts and numbers. {@link #deleteCreated()} removes every
 * training row and every provider row; status history and audit entries are append-only and stay.
 * The quiz of {@link #content} has two questions: {@code q-1} (SINGLE_CHOICE, {@code a} correct) and
 * {@code q-2} (MULTIPLE_CHOICE, {@code a} and {@code c} correct). With the market's illustrative
 * pass mark of 80, both must be right to pass.
 */
final class TrainingFixtures {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID STAFF_ID = UUID.fromString("01a2b4f0-0000-7000-8000-00000000f0a1");

	static final Actor STAFF = Actor.staff(STAFF_ID.toString());

	/** A second staff member, who approves what {@link #STAFF} proposes (Q1 maker-checker). */
	static final UUID CHECKER_ID = UUID.fromString("01a2b4f0-0000-7000-8000-00000000f0a2");

	static final Actor CHECKER = Actor.staff(CHECKER_ID.toString());

	/** A service category of the Ethiopian seed catalogue. */
	static final String CATEGORY = "cleaning";

	/** The Ethiopian seed skill of {@link #CATEGORY}, with the illustrative levels level-1 to level-3. */
	static final String SKILL = "cleaner";

	static final QuizSubmission PASSING = submission("en", answer("q-1", "a"), answer("q-2", "a", "c"));

	static final QuizSubmission FAILING = submission("en", answer("q-1", "b"), answer("q-2", "a", "c"));

	private static final AtomicInteger NUMBERS = new AtomicInteger();

	final TrainingLibraryService library;

	final MyTrainingService my;

	final ProviderService providers;

	final StatusHistory history;

	final Timers timers;

	final JdbcClient jdbc;

	final ApplicationContext context;

	final Clock clock;

	final CertificationPathService paths;

	final CertificationAwardService awards;

	final ProviderDirectory directory;

	final TrainingSignOffService signOffs;

	final TrainingRecordService records;

	private final TransactionTemplate transactions;

	TrainingFixtures(ApplicationContext context) {
		this.context = context;
		this.library = context.getBean(TrainingLibraryService.class);
		this.my = context.getBean(MyTrainingService.class);
		this.providers = context.getBean(ProviderService.class);
		this.history = context.getBean(StatusHistory.class);
		this.timers = context.getBean(Timers.class);
		this.jdbc = context.getBean(JdbcClient.class);
		this.clock = context.getBean(Clock.class);
		this.paths = context.getBean(CertificationPathService.class);
		this.awards = context.getBean(CertificationAwardService.class);
		this.directory = context.getBean(ProviderDirectory.class);
		this.signOffs = context.getBean(TrainingSignOffService.class);
		this.records = context.getBean(TrainingRecordService.class);
		this.transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
	}

	static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	<T> T inTransaction(Supplier<T> work) {
		return inEthiopia(() -> this.transactions.execute(status -> work.get()));
	}

	static String uniqueCode(String prefix) {
		return prefix + "-" + NUMBERS.incrementAndGet();
	}

	static List<TrainingText> texts(String text) {
		return List.of(new TrainingText("am", text + " (am)"), new TrainingText("en", text + " (en)"));
	}

	/**
	 * Complete content in Amharic and English: two lessons and, when asked, the two-question quiz,
	 * both of whose questions are about lesson-1 (Q9; a published lesson needs two questions).
	 */
	static TrainingModuleContent content(boolean quiz, boolean signOff) {
		TrainingQuiz questions = new TrainingQuiz(List.of(
				new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE, texts("Test question one"), null,
						List.of(option("a", true), option("b", false)), "lesson-1"),
				new QuizQuestion("q-2", QuizQuestionType.MULTIPLE_CHOICE, texts("Test question two"), null,
						List.of(option("a", true), option("b", false), option("c", true)), "lesson-1")));
		return new TrainingModuleContent(texts("Test module"), texts("Test summary"), List.of(CATEGORY),
				List.of("am", "en"), signOff, null,
				List.of(new TrainingLesson("lesson-1", texts("Test lesson one"), texts("Test body one"), List.of()),
						new TrainingLesson("lesson-2", texts("Test lesson two"), List.of(), List.of())),
				quiz ? questions : null);
	}

	static QuizOption option(String id, boolean correct) {
		return new QuizOption(id, texts("Test option " + id), null, correct);
	}

	static QuizSubmission.Answer answer(String questionId, String... optionIds) {
		return new QuizSubmission.Answer(questionId, List.of(optionIds));
	}

	static QuizSubmission submission(String language, QuizSubmission.Answer... answers) {
		return new QuizSubmission(language, List.of(answers), null, null, null);
	}

	TrainingModuleView draft(String code, boolean signOff) {
		return inEthiopia(() -> this.library
			.create(new NewTrainingModule(code, texts("Test module"), List.of(CATEGORY), signOff), STAFF));
	}

	/** A PUBLISHED module at version 1. */
	TrainingModuleView published(boolean quiz, boolean signOff) {
		return published(uniqueCode("test-module"), content(quiz, signOff));
	}

	TrainingModuleView published(String code, TrainingModuleContent content) {
		TrainingModuleView created = draft(code, content.practicalSignOffRequired());
		TrainingModuleView drafted = inEthiopia(
				() -> this.library.replaceDraft(created.id(), created.lockVersion(), content, STAFF));
		// Q12: reviewed by a native speaker in every language it offers, so it counts for certification.
		return inEthiopia(
				() -> this.library.publish(drafted.id(), drafted.lockVersion(), null, content.languages(), STAFF));
	}

	/** Publishes the module's draft again, as its next version. */
	TrainingModuleView republish(UUID moduleId) {
		TrainingModuleView module = inEthiopia(() -> this.library.get(moduleId));
		return inEthiopia(() -> this.library.publish(moduleId, module.lockVersion(), null, module.draft().languages(),
				STAFF));
	}

	TrainingModuleView retire(UUID moduleId) {
		TrainingModuleView module = inEthiopia(() -> this.library.get(moduleId));
		return inEthiopia(() -> this.library.retire(moduleId, module.lockVersion(), "Test reason", STAFF));
	}

	/** An APPLICANT provider record, linked to a new account ID. */
	Provider provider() {
		UUID providerId = inEthiopia(() -> this.providers.create(new NewProvider(ApplicationChannel.WALK_IN,
				"Test Provider Echo", "Echo", fakePhoneNumber(), List.of("en"), 2, List.of(CATEGORY), List.of(), null,
				null), STAFF, ProviderAccess.BACKEND)).id();
		UUID account = UuidV7.next();
		link(providerId, account);
		return new Provider(providerId, account);
	}

	void link(UUID providerId, UUID account) {
		this.jdbc.sql("update providers set account_id = :account where id = :id")
			.param("account", account)
			.param("id", providerId)
			.update();
	}

	static String fakePhoneNumber() {
		return "+25190088" + String.format("%04d", NUMBERS.incrementAndGet() % 10_000);
	}

	MyQuizAttemptView issue(Provider provider, UUID moduleId, int version) {
		return inEthiopia(() -> this.my.issueAttempt(provider.account(), moduleId, version, idempotencyKey()));
	}

	MyQuizAttemptView submit(Provider provider, UUID attemptId, QuizSubmission submission) {
		return inEthiopia(() -> this.my.submit(provider.account(), attemptId, submission));
	}

	/** Issues the module's version 1 to the provider and passes it. */
	MyQuizAttemptView pass(Provider provider, UUID moduleId) {
		MyQuizAttemptView attempt = issue(provider, moduleId, 1);
		return submit(provider, attempt.attemptId(), PASSING);
	}

	static CertificationPathLevelInput level(String levelCode, @Nullable Integer validForMonths, UUID... modules) {
		return new CertificationPathLevelInput(levelCode, List.of(modules), validForMonths);
	}

	CertificationPathView pathOf(String skillCode) {
		return inEthiopia(() -> this.paths.list())
			.stream()
			.filter(path -> path.skillCode().equals(skillCode))
			.findFirst()
			.orElseThrow();
	}

	/** Replaces the skill's path, as staff do, from its current lock version. */
	CertificationPathView path(String skillCode, CertificationPathLevelInput... levels) {
		return replace(skillCode, pathOf(skillCode).lockVersion(), levels);
	}

	/** Replaces the skill's path as two staff members do (Q1): {@link #STAFF} proposes, {@link #CHECKER} approves. */
	CertificationPathView replace(String skillCode, long lockVersion, CertificationPathLevelInput... levels) {
		CertificationPathChangeView change = inEthiopia(
				() -> this.paths.propose(skillCode, lockVersion, List.of(levels), null, STAFF));
		return inEthiopia(() -> this.paths.approve(change.id(), CHECKER));
	}

	/** The level the provider record holds for the skill; null for none or a skill not held. */
	@Nullable String levelOf(UUID providerId, String skillCode) {
		return inEthiopia(() -> this.directory.find(providerId))
			.orElseThrow()
			.skills()
			.stream()
			.filter(skill -> skill.skillCode().equals(skillCode))
			.findFirst()
			.map(skill -> skill.certificationLevel())
			.orElse(null);
	}

	/** The provider's awards, newest first. */
	List<CertificationAwardView> awardsOf(UUID providerId) {
		return inEthiopia(() -> this.awards.list(providerId, null, null, null, null, 100)).items();
	}

	List<Timer> expiryTimersOf(UUID awardId) {
		// The award's grace timers (Q14) have the same target.
		return inEthiopia(() -> this.timers.findByTarget(CertificationExpiry.target(awardId)))
			.stream()
			.filter(timer -> timer.action().equals(CertificationExpiry.ACTION))
			.toList();
	}

	/** Waits up to 30 seconds for an asynchronous listener's effect. */
	static void eventually(Supplier<Boolean> condition) {
		long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
		while (!condition.get()) {
			if (System.nanoTime() > until) {
				throw new AssertionError("The condition did not hold within 30 seconds");
			}
			try {
				Thread.sleep(100);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}

	/** Records a practical sign-off of the module, assessed today, by {@link #STAFF}. */
	PracticalSignOffView signOff(Provider provider, UUID moduleId, SignOffOutcome outcome) {
		return inEthiopia(() -> this.signOffs.record(provider.id(), moduleId, outcome,
				java.time.LocalDate.ofInstant(this.clock.instant(), java.time.ZoneId.of("Africa/Addis_Ababa")),
				"Test note", STAFF, idempotencyKey()));
	}

	static String idempotencyKey() {
		return UuidV7.next().toString();
	}

	/** Changes the market's pass mark; {@link #deleteCreated()} restores the seeded one. */
	void passMark(int percent) {
		this.jdbc.sql("update training_settings set quiz_pass_mark_percent = :percent where market_id = :market")
			.param("percent", percent)
			.param("market", ETHIOPIA)
			.update();
	}

	/** Changes the market's quiz settings; {@link #deleteCreated()} restores the seeded ones. */
	void settings(@Nullable Integer retakeLimit, int retakeWaitHours, boolean offlineAttemptsCount) {
		this.jdbc.sql("""
				update training_settings set quiz_retake_limit = :limit, quiz_retake_wait_hours = :wait,
				    offline_attempts_count = :offline
				where market_id = :market
				""")
			.param("limit", retakeLimit)
			.param("wait", retakeWaitHours)
			.param("offline", offlineAttemptsCount)
			.param("market", ETHIOPIA)
			.update();
	}

	String statusOf(String table, UUID id) {
		return this.jdbc.sql("select status from " + table + " where id = :id").param("id", id).query(String.class).single();
	}

	/** Puts a record in a status directly, with the history entry that keeps its history continuous. */
	void force(String table, String recordType, UUID id, String to) {
		inTransaction(() -> {
			String from = statusOf(table, id);
			if (!from.equals(to)) {
				this.jdbc.sql("update " + table + " set status = :to where id = :id").param("to", to).param("id", id)
					.update();
				this.history.recordTransition(new StatusChange(recordType, id, ETHIOPIA, from, to, "TEST_SET_UP", STAFF,
						"test-suite", "test set-up", this.clock.instant()));
			}
			return null;
		});
	}

	List<Timer> timersOf(UUID attemptId) {
		return inEthiopia(() -> this.timers.findByTarget(QuizAttemptExpiry.target(attemptId)));
	}

	/** Runs a due timer's handler as the scheduler would: in its market and a transaction. */
	void fire(Timer timer) {
		TimerHandler handler = this.context.getBeansOfType(TimerHandler.class)
			.values()
			.stream()
			.filter(candidate -> candidate.action().equals(timer.action()))
			.findFirst()
			.orElseThrow();
		inTransaction(() -> {
			handler.handle(timer);
			return null;
		});
	}

	long count(String table, Map<String, Object> where) {
		StringBuilder sql = new StringBuilder("select count(*) from " + table + " where true");
		where.keySet().forEach(column -> sql.append(" and ").append(column).append(" = :").append(column));
		JdbcClient.StatementSpec statement = this.jdbc.sql(sql.toString());
		for (Map.Entry<String, Object> entry : where.entrySet()) {
			statement = statement.param(entry.getKey(), entry.getValue());
		}
		return statement.query(Long.class).single();
	}

	void deleteCreated() {
		// A path change's listener evaluates every provider of the market, holding each one's lock: let
		// the ones still running finish before the rows go, so none reaches into the next test.
		eventually(() -> this.jdbc.sql("""
				select count(*) from event_publication
				where completion_date is null and coalesce(status, '') not in ('FAILED', 'ABANDONED')
				  and event_type = :type
				""").param("type", CertificationPathChanged.class.getName()).query(Long.class).single() == 0);
		this.jdbc.sql("delete from shared_timer where target_type in (:types)")
			.param("types", List.of(QuizAttemptExpiry.TARGET_TYPE, TrainingIdempotency.PURGE_TARGET_TYPE,
					CertificationExpiry.TARGET_TYPE))
			.update();
		for (String table : List.of("training_certification_awards", "training_certification_path_changes",
				"training_certification_paths",
				"training_completions", "training_practical_sign_offs", "training_quiz_attempts", "training_lesson_views",
				"training_idempotency_keys", "training_module_versions", "training_modules")) {
			this.jdbc.sql("delete from " + table).update();
		}
		this.jdbc.sql("""
				update training_settings set quiz_retake_limit = 3, quiz_retake_wait_hours = 24,
				    offline_attempts_count = true, quiz_pass_mark_percent = 80, certification_grace_days = 90,
				    certification_languages = case when market_id = :ethiopia then '["am","en"]' else '["en"]' end
				""").param("ethiopia", ETHIOPIA).update();
		for (String table : List.of("provider_exception_slots", "provider_availability_exceptions",
				"provider_weekly_slots", "provider_availabilities", "provider_leave_requests", "provider_document_files",
				"provider_stage_records", "provider_documents", "provider_skills", "provider_category_activations",
				"provider_zones", "providers")) {
			this.jdbc.sql("delete from " + table).update();
		}
	}

	/** A provider record and the account that signs in as it. */
	record Provider(UUID id, UUID account) {
	}

}
