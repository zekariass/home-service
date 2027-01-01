package com.homeservice.api.training;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.QuizAttemptLifecycle.Event;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;
import com.homeservice.api.training.TrainingProviders.OpenRecord;
import com.homeservice.api.training.TrainingSecrets.Purpose;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.LessonViewEntity;
import com.homeservice.api.training.persistence.LessonViewRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;
import com.homeservice.api.training.persistence.TrainingModuleVersionEntity;
import com.homeservice.api.training.persistence.TrainingModuleVersionRepository;
import com.homeservice.api.training.persistence.TrainingSettingsEntity;

/**
 * The provider app's academy (training.yaml {@code /api/v1/provider/training/...}): the modules
 * with the provider's progress, a module's content in one language, its offline package, lesson
 * views, and quiz attempts, which the server issues and grades. Every method acts on the open
 * provider record of the signed-in account ({@code accountId}), in the caller's market scope; the
 * provider acts as {@code Actor.provider(accountId)}, as in the provider module.
 * <p>
 * <b>Answer keys never leave this class</b> for the provider: every view it returns is built
 * without the options' {@code correct} flags and without the count of correct answers (Q9).
 * Requests that change what the provider has done take the provider's lock first, so attempts,
 * submissions and completions of one provider are handled one after the other.
 */
@Service
public class MyTrainingService {

	static final String ISSUE_OPERATION = "issueMyQuizAttempt";

	private final TrainingModuleRepository modules;

	private final TrainingModuleVersionRepository versions;

	private final LessonViewRepository views;

	private final QuizAttemptRepository attempts;

	private final TrainingCompletionRepository completions;

	private final PracticalSignOffRepository signOffs;

	private final TrainingProviders providers;

	private final ProviderTrainingLocks locks;

	private final TrainingIdempotency idempotency;

	private final TrainingSecrets secrets;

	private final TrainingRecords records;

	private final TrainingTransitions transitions;

	private final Timers timers;

	private final CertificationPaths paths;

	private final CertificationAwardRepository awards;

	MyTrainingService(TrainingModuleRepository modules, TrainingModuleVersionRepository versions,
			LessonViewRepository views, QuizAttemptRepository attempts, TrainingCompletionRepository completions,
			TrainingProviders providers, ProviderTrainingLocks locks, TrainingIdempotency idempotency,
			TrainingSecrets secrets, TrainingRecords records,
			TrainingTransitions transitions, Timers timers, CertificationPaths paths, PracticalSignOffRepository signOffs,
			CertificationAwardRepository awards) {
		this.modules = modules;
		this.versions = versions;
		this.views = views;
		this.attempts = attempts;
		this.completions = completions;
		this.providers = providers;
		this.locks = locks;
		this.idempotency = idempotency;
		this.secrets = secrets;
		this.records = records;
		this.transitions = transitions;
		this.timers = timers;
		this.paths = paths;
		this.signOffs = signOffs;
		this.awards = awards;
	}

	/**
	 * Every PUBLISHED module of the market (Q11), optionally of one category, by code, with the
	 * provider's progress. {@code relevantSkillCodes} are the skills of the provider's categories
	 * whose certification path requires the module; those modules come first, then by code.
	 * OPEN-QUESTION (P1.T0-C, Q11; https://github.com/zekariass/home-service/pull/94): which
	 * modules a provider may see and take is not settled. Placeholder: every published module.
	 */
	@Transactional(readOnly = true)
	public List<MyTrainingModuleSummaryView> modules(UUID accountId, @Nullable String categoryCode) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		List<TrainingModuleEntity> published = this.modules.findByStatusOrderByCodeAsc(TrainingModuleStatus.PUBLISHED);
		Map<UUID, TrainingModuleVersionEntity> current = published.isEmpty() ? Map.of()
				: this.versions.findCurrentVersions(published.stream().map(TrainingModuleEntity::id).toList())
					.stream()
					.collect(Collectors.toMap(TrainingModuleVersionEntity::getModuleId, Function.identity()));
		ProviderTrainingState state = state(provider.providerId());
		Map<UUID, List<String>> relevant = relevantSkills(this.providers.categoriesOf(accountId));
		List<MyTrainingModuleSummaryView> items = new ArrayList<>();
		for (TrainingModuleEntity module : published) {
			TrainingModuleVersionEntity version = current.get(module.id());
			if (version == null) {
				continue;
			}
			TrainingModuleContent content = ContentCodec.read(version.getContent());
			if (categoryCode != null && !content.categoryCodes().contains(categoryCode)) {
				continue;
			}
			items.add(new MyTrainingModuleSummaryView(module.id(), module.getCode(), content.names(),
					content.categoryCodes(), version.getVersionNumber(), content.languages(),
					content.practicalSignOffRequired(), content.quiz() != null, content.lessons().size(),
					content.languages()
						.stream()
						.map(language -> new MyTrainingModuleSummaryView.DownloadSize(language,
								ProviderContent.sizeBytes(content, language)))
						.toList(),
					relevant.getOrDefault(module.id(), List.of()), state.progress(module.id(), content)));
		}
		items.sort(LIST_ORDER);
		return items;
	}

	/**
	 * The module's current version in one language, without answer keys, with the provider's
	 * progress. A RETIRED module only while the provider has an open attempt of it, in that
	 * attempt's version.
	 * @param language the language asked for, or null for the provider's
	 * @throws TrainingModuleNotFoundException for a DRAFT module, or a RETIRED one without an open
	 * attempt
	 * @throws TrainingInvalidInputException {@code language_not_offered}
	 */
	@Transactional(readOnly = true)
	public MyTrainingModuleView module(UUID accountId, UUID moduleId, @Nullable String language) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		TrainingModuleEntity module = findNeverPublishedAsMissing(moduleId);
		ProviderTrainingState state = state(provider.providerId());
		TrainingModuleVersionEntity version;
		if (module.getStatus() == TrainingModuleStatus.RETIRED) {
			version = state.open(moduleId)
				.map(attempt -> version(module, attempt.getModuleVersion()))
				.orElseThrow(() -> new TrainingModuleNotFoundException(moduleId));
		}
		else {
			version = currentVersion(module);
		}
		TrainingModuleContent content = ContentCodec.read(version.getContent());
		String chosen = ProviderContent.language(content, language, provider.languages());
		return new MyTrainingModuleView(
				ProviderContent.view(module, version, content, chosen, settingsPassMark(version, content)),
				content.languages(), state.progress(moduleId, currentContent(module)));
	}

	/**
	 * The offline package of one version in one language. Content files arrive with P1.T1c
	 * (P0.16's training file purpose, Follow-ups): until then a version has no media files, so
	 * the package has none and no signed URL is issued.
	 * @throws TrainingStateConflictException for a version that is neither the current one of a
	 * module that is not RETIRED nor the version of the provider's open attempt
	 */
	@Transactional(readOnly = true)
	public MyTrainingPackageView download(UUID accountId, UUID moduleId, int version, String language) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		TrainingModuleEntity module = findNeverPublishedAsMissing(moduleId);
		ProviderTrainingState state = state(provider.providerId());
		boolean current = module.getStatus() != TrainingModuleStatus.RETIRED
				&& Objects.equals(module.getCurrentVersion(), version);
		boolean ofOpenAttempt = state.open(moduleId).filter(attempt -> attempt.getModuleVersion() == version).isPresent();
		if (!current && !ofOpenAttempt) {
			throw new TrainingStateConflictException((module.getStatus() == TrainingModuleStatus.RETIRED)
					? "The module is retired." : "The version is not the module's current one.");
		}
		TrainingModuleVersionEntity found = version(module, version);
		TrainingModuleContent content = ContentCodec.read(found.getContent());
		if (!content.languages().contains(language)) {
			throw new TrainingInvalidInputException("/language", "language_not_offered");
		}
		return new MyTrainingPackageView(
				ProviderContent.view(module, found, content, language, settingsPassMark(found, content)), List.of(), 0,
				this.records.now());
	}

	/**
	 * Adds lessons to the set the provider has viewed (Q10: progress only). A lesson already
	 * recorded keeps its first record, so sending the same list again changes nothing.
	 * OPEN-QUESTION (P1.T0-C, Q10; https://github.com/zekariass/home-service/pull/94): whether
	 * viewing every lesson is needed before the quiz or a completion is not settled. Placeholder:
	 * lesson views record progress only and gate nothing.
	 * @throws TrainingInvalidInputException {@code unknown_version}, {@code unknown_lesson}
	 */
	@Transactional
	public MyTrainingProgressView recordLessonViews(UUID accountId, UUID moduleId, int version,
			List<ViewedLesson> lessons) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		TrainingModuleEntity module = findNeverPublishedAsMissing(moduleId);
		TrainingModuleVersionEntity found = this.versions.findByModuleIdAndVersionNumber(moduleId, version)
			.orElseThrow(() -> new TrainingInvalidInputException("/version", "unknown_version"));
		TrainingModuleContent content = ContentCodec.read(found.getContent());
		Set<String> lessonIds = content.lessons().stream().map(TrainingLesson::id).collect(Collectors.toSet());
		List<InputError> errors = new ArrayList<>();
		for (int i = 0; i < lessons.size(); i++) {
			if (!lessonIds.contains(lessons.get(i).lessonId())) {
				errors.add(new InputError("/lessons/" + i + "/lessonId", "unknown_lesson"));
			}
		}
		TrainingInvalidInputException.throwIfAny("The lessons are not acceptable.", errors);
		this.locks.lock(provider.providerId());
		Set<String> recorded = this.views
			.findByProviderIdAndModuleIdOrderByReceivedAtAscLessonIdAsc(provider.providerId(), moduleId)
			.stream()
			.map(LessonViewEntity::getLessonId)
			.collect(Collectors.toSet());
		Map<String, ViewedLesson> added = new LinkedHashMap<>();
		lessons.forEach(lesson -> {
			if (!recorded.contains(lesson.lessonId())) {
				added.putIfAbsent(lesson.lessonId(), lesson);
			}
		});
		Instant now = this.records.now();
		added.values()
			.forEach(lesson -> this.views.save(new LessonViewEntity(provider.providerId(), moduleId, lesson.lessonId(),
					version, lesson.viewedAt(), now)));
		this.views.flush();
		return state(provider.providerId()).progress(moduleId, currentContent(module));
	}

	/**
	 * Issues an attempt of the module's quiz, bound to its current version, open until the market's
	 * {@code quizAttemptExpiryHours} have passed (Q4), with its expiry timer. A retry with the same
	 * Idempotency-Key gets the first request's answer again ({@link TrainingIdempotency}): the
	 * attempt it issued, as it is now, or the refusal it got.
	 * @throws TrainingStateConflictException for a RETIRED module, one without a quiz, a version
	 * that is not current, or a provider who already has a counted PASSED attempt
	 * @throws QuizConflictException {@code quiz-attempt-open}, {@code quiz-retake-not-allowed}
	 * @throws TrainingRefusalReplayException for a retry of a refused request
	 * @throws TrainingIdempotencyKeyReusedException for the key of another request
	 */
	// A final refusal commits: its key keeps it, with what the request did before it (an attempt
	// past its expiry, expired by the server's clock).
	@Transactional(noRollbackFor = { TrainingModuleNotFoundException.class, TrainingStateConflictException.class,
			QuizConflictException.class })
	public MyQuizAttemptView issueAttempt(UUID accountId, UUID moduleId, int version, String idempotencyKey) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		this.locks.lock(provider.providerId());
		Instant now = this.records.now();
		TrainingIdempotency.Request request = new TrainingIdempotency.Request(ISSUE_OPERATION, "PROVIDER:" + accountId,
				idempotencyKey, ISSUE_OPERATION + "\n" + moduleId + "\n" + version);
		Optional<TrainingIdempotency.Answer> first = this.idempotency.find(request, now);
		if (first.isPresent()) {
			TrainingRefusalReplayException refusal = first.get().refusal();
			if (refusal != null) {
				throw refusal;
			}
			UUID issuedId = Objects.requireNonNull(first.get().resultId());
			return view(this.attempts.findById(issuedId)
				.orElseThrow(() -> new IllegalStateException("Stored idempotency result is missing")));
		}
		QuizAttemptEntity attempt;
		try {
			attempt = issue(provider.providerId(), accountId, moduleId, version, now);
		}
		catch (TrainingModuleNotFoundException | TrainingStateConflictException | QuizConflictException refusal) {
			if (TransactionAspectSupport.currentTransactionStatus().isRollbackOnly()
					|| !this.idempotency.refused(request, refusal, now)) {
				TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
			}
			throw refusal;
		}
		this.idempotency.succeeded(request, attempt.id(), now);
		return view(attempt);
	}

	private QuizAttemptEntity issue(UUID providerId, UUID accountId, UUID moduleId, int version, Instant now) {
		TrainingModuleEntity module = findNeverPublishedAsMissing(moduleId);
		if (module.getStatus() == TrainingModuleStatus.RETIRED) {
			throw new TrainingStateConflictException("The module is retired.");
		}
		TrainingModuleVersionEntity current = currentVersion(module);
		TrainingModuleContent content = ContentCodec.read(current.getContent());
		TrainingQuiz quiz = content.quiz();
		if (quiz == null) {
			throw new TrainingStateConflictException("The module has no quiz.");
		}
		if (current.getVersionNumber() != version) {
			throw new TrainingStateConflictException("The version is not the module's current one.");
		}
		Optional<QuizAttemptEntity> issued = this.attempts.findByProviderIdAndModuleIdAndStatus(providerId,
				moduleId, QuizAttemptStatus.ISSUED);
		if (issued.isPresent()) {
			if (now.isBefore(issued.get().getExpiresAt())) {
				throw QuizConflictException.attemptOpen(issued.get().id());
			}
			// Past its expiry, but the timer has not run yet: it expires now, by the server's clock.
			this.transitions.changeAttempt(issued.get(), Event.EXPIRE, TrainingRecords.system(),
					new QuizAttemptLifecycle.Context(false, true));
			QuizAttemptExpiry.cancel(this.timers, issued.get().id());
		}
		TrainingSettingsEntity settings = this.records.settings();
		ProviderTrainingState state = state(providerId, settings, now);
		if (state.passed(moduleId) && !state.refresherDue(moduleId)) {
			throw new TrainingStateConflictException("The quiz is passed already.");
		}
		Instant waitUntil = state.waitUntil(moduleId);
		if (waitUntil != null) {
			throw QuizConflictException.retakeNotAllowed(waitUntil);
		}
		int passMark = Objects.requireNonNull(current.getPassMarkPercent(), "A version with a quiz has a pass mark");
		QuizAttemptEntity attempt = this.attempts.saveAndFlush(new QuizAttemptEntity(providerId, moduleId,
				version, now, now.plus(Duration.ofHours(settings.getQuizAttemptExpiryHours())), quiz.questions().size(),
				passMark));
		this.records.recordCreated(QuizAttemptLifecycle.RECORD_TYPE, attempt.id(), QuizAttemptStatus.ISSUED,
				QuizAttemptLifecycle.ISSUED_EVENT, Actor.provider(accountId.toString()));
		this.timers.schedule(QuizAttemptExpiry.timer(attempt));
		return attempt;
	}

	/**
	 * One of the provider's attempts, with its result once SUBMITTED: the outcome only (Q9).
	 * @throws QuizAttemptNotFoundException for an attempt that is not the provider's
	 */
	@Transactional(readOnly = true)
	public MyQuizAttemptView attempt(UUID accountId, UUID attemptId) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		return this.attempts.findById(attemptId)
			.filter(attempt -> attempt.getProviderId().equals(provider.providerId()))
			.map(MyTrainingService::view)
			.orElseThrow(() -> new QuizAttemptNotFoundException(attemptId));
	}

	/**
	 * Grades the answers of an ISSUED attempt against its version, once (training.yaml "QUIZZES").
	 * The same answers again get the attempt as it is now; other answers for a submitted attempt
	 * get 409. A counted PASSED result may complete the module, in the same transaction.
	 * @throws QuizAttemptNotFoundException for an attempt that is not the provider's
	 * @throws QuizConflictException {@code quiz-attempt-closed}, {@code quiz-attempt-already-submitted}
	 * @throws TrainingInvalidInputException for answers that do not fit the version's questions,
	 * judged without the answer key
	 */
	@Transactional
	public MyQuizAttemptView submit(UUID accountId, UUID attemptId, QuizSubmission submission) {
		OpenRecord provider = this.providers.openRecordOf(accountId);
		this.locks.lock(provider.providerId());
		QuizAttemptEntity attempt = this.attempts.findForUpdate(attemptId)
			.filter(found -> found.getProviderId().equals(provider.providerId()))
			.orElseThrow(() -> new QuizAttemptNotFoundException(attemptId));
		String canonical = Grading.canonical(submission);
		if (attempt.getFingerprint() != null) {
			// Submitted before (and perhaps VOIDED since): the same answers get the attempt as it is now.
			if (this.secrets.matches(Purpose.QUIZ_SUBMISSION, canonical, attempt.getFingerprint(),
					attempt.getFingerprintKeyId())) {
				return view(attempt);
			}
			throw QuizConflictException.alreadySubmitted();
		}
		Instant now = this.records.now();
		if (attempt.getStatus() != QuizAttemptStatus.ISSUED || !now.isBefore(attempt.getExpiresAt())) {
			throw QuizConflictException.closed();
		}
		TrainingModuleEntity module = this.modules.findById(attempt.getModuleId())
			.orElseThrow(() -> new IllegalStateException("The attempt's module is missing"));
		TrainingModuleContent content = ContentCodec.read(version(module, attempt.getModuleVersion()).getContent());
		TrainingQuiz quiz = Objects.requireNonNull(content.quiz(), "An attempt's version has a quiz");
		TrainingInvalidInputException.throwIfAny("The answers are not acceptable.",
				Grading.check(quiz, content.languages(), submission));
		Grading.Graded graded = Grading.grade(quiz, submission, attempt.getPassMarkPercent());
		TrainingSettingsEntity settings = this.records.settings();
		// Q4: device claims are never used; the window runs on the server's clock.
		boolean counts = settings.isOfflineAttemptsCount() || !Duration.between(attempt.getIssuedAt(), now)
			.minusMinutes(settings.getOnlineSubmissionWindowMinutes())
			.isPositive();
		Actor actor = Actor.provider(accountId.toString());
		attempt.submitted(new QuizAttemptEntity.Submission(now, submission.language(), graded.outcome(),
				graded.correctCount(), counts, ContentCodec.writeAnswers(graded.answers()),
				this.secrets.fingerprint(Purpose.QUIZ_SUBMISSION, canonical), this.secrets.keyId(),
				submission.startedAt(), submission.completedAt(), submission.takenOffline()));
		// The grade is stored first, so the completion the transition evaluates sees it.
		this.transitions.changeAttempt(attempt, Event.SUBMIT, actor,
				new QuizAttemptLifecycle.Context(now.isBefore(attempt.getExpiresAt()), true));
		return view(attempt);
	}

	/**
	 * For each module, the skills in the provider's categories whose certification path requires
	 * it at some level, in the skills' configured order.
	 */
	private Map<UUID, List<String>> relevantSkills(List<String> categories) {
		Map<UUID, List<String>> relevant = new LinkedHashMap<>();
		for (CertificationPaths.Path path : this.paths.all()) {
			if (!categories.contains(path.skill().categoryCode())) {
				continue;
			}
			path.levels()
				.stream()
				.flatMap(level -> level.requiredModuleIds().stream())
				.distinct()
				.forEach(moduleId -> relevant.computeIfAbsent(moduleId, id -> new ArrayList<>()).add(path.skill().code()));
		}
		return relevant;
	}

	private ProviderTrainingState state(UUID providerId) {
		return state(providerId, this.records.settings(), this.records.now());
	}

	private ProviderTrainingState state(UUID providerId, TrainingSettingsEntity settings, Instant now) {
		List<TrainingCompletionEntity> completed = this.completions.findByProviderIdAndStatus(providerId,
				TrainingCompletionStatus.COMPLETED);
		return new ProviderTrainingState(this.views.findByProviderIdOrderByReceivedAtAscLessonIdAsc(providerId),
				this.attempts.findByProviderIdOrderByIssuedAtDesc(providerId), completed,
				this.signOffs.findByProviderIdOrderByRecordedAtDescIdDesc(providerId),
				TrainingCompletionRecorder.refresherDueModules(completed,
						this.awards.findByProviderIdOrderByAwardedAtDescIdDesc(providerId)),
				settings, now);
	}

	/** The module, or 404 when it was never published (a DRAFT). */
	private TrainingModuleEntity findNeverPublishedAsMissing(UUID moduleId) {
		return this.modules.findById(moduleId)
			.filter(module -> module.getCurrentVersion() != null)
			.orElseThrow(() -> new TrainingModuleNotFoundException(moduleId));
	}

	private TrainingModuleVersionEntity currentVersion(TrainingModuleEntity module) {
		return version(module, Objects.requireNonNull(module.getCurrentVersion(), "A published module has a version"));
	}

	private TrainingModuleContent currentContent(TrainingModuleEntity module) {
		return ContentCodec.read(currentVersion(module).getContent());
	}

	private TrainingModuleVersionEntity version(TrainingModuleEntity module, int version) {
		return this.versions.findByModuleIdAndVersionNumber(module.id(), version)
			.orElseThrow(() -> new IllegalStateException("Version " + version + " of a module is missing"));
	}

	private static int settingsPassMark(TrainingModuleVersionEntity version, TrainingModuleContent content) {
		return (content.quiz() == null) ? 0 : Objects.requireNonNull(version.getPassMarkPercent(), "pass mark");
	}

	/**
	 * The provider's view of an attempt (Q9, decided): the outcome and the lessons of the questions
	 * answered wrongly, never the correct count, which answers were wrong, or the answer key.
	 */
	static MyQuizAttemptView view(QuizAttemptEntity attempt) {
		MyQuizAttemptView.Result result = null;
		if (attempt.getStatus() == QuizAttemptStatus.SUBMITTED || attempt.getFingerprint() != null) {
			result = new MyQuizAttemptView.Result(Objects.requireNonNull(attempt.getReceivedAt()),
					Objects.requireNonNull(attempt.getLanguage()), Objects.requireNonNull(attempt.getOutcome()),
					attempt.getQuestionCount(), attempt.getPassMarkPercent(),
					Boolean.TRUE.equals(attempt.getCountsTowardCompletion()), missedLessonIds(attempt));
		}
		return new MyQuizAttemptView(attempt.id(), attempt.getModuleId(), attempt.getModuleVersion(),
				attempt.getStatus(), attempt.getIssuedAt(), attempt.getExpiresAt(), result);
	}

	/** The lessons of the wrongly answered questions that name one, each once, in question order (Q9). */
	static List<String> missedLessonIds(QuizAttemptEntity attempt) {
		if (attempt.getAnswers() == null) {
			return List.of();
		}
		return ContentCodec.readAnswers(attempt.getAnswers())
			.stream()
			.filter(answer -> !answer.correct() && answer.lessonId() != null)
			.map(answer -> Objects.requireNonNull(answer.lessonId()))
			.distinct()
			.toList();
	}

	/** Comparator kept for the list's documented order: relevant modules first, then by code. */
	static final Comparator<MyTrainingModuleSummaryView> LIST_ORDER = Comparator
		.comparing((MyTrainingModuleSummaryView item) -> item.relevantSkillCodes().isEmpty())
		.thenComparing(MyTrainingModuleSummaryView::code);

}
