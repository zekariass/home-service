package com.homeservice.api.training;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.training.persistence.LessonViewEntity;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingSettingsEntity;

/**
 * What one provider has done in the academy, read once per request: lesson views, quiz attempts
 * and COMPLETED completions, by module. It answers the progress and retake questions of
 * training.yaml ("QUIZZES", Q3, Q4, Q9) by the server's clock, {@code now}.
 */
final class ProviderTrainingState {

	private final Map<UUID, List<LessonViewEntity>> views;

	private final Map<UUID, List<QuizAttemptEntity>> attempts;

	private final Map<UUID, TrainingCompletionEntity> completions;

	private final Map<UUID, List<PracticalSignOffEntity>> signOffs;

	private final Set<UUID> refresherDue;

	private final TrainingSettingsEntity settings;

	private final Instant now;

	/**
	 * @param signOffsNewestFirst the provider's practical sign-offs, newest first
	 * @param refresherDue the modules whose completion is due for a refresher (Q6,
	 * {@link TrainingCompletionRecorder#refresherDueModules})
	 */
	ProviderTrainingState(List<LessonViewEntity> views, List<QuizAttemptEntity> attempts,
			List<TrainingCompletionEntity> completions, List<PracticalSignOffEntity> signOffsNewestFirst,
			Set<UUID> refresherDue, TrainingSettingsEntity settings, Instant now) {
		this.refresherDue = Set.copyOf(refresherDue);
		this.views = views.stream().collect(Collectors.groupingBy(LessonViewEntity::getModuleId));
		this.attempts = attempts.stream().collect(Collectors.groupingBy(QuizAttemptEntity::getModuleId));
		this.completions = completions.stream()
			.collect(Collectors.toMap(TrainingCompletionEntity::getModuleId, completion -> completion));
		this.signOffs = signOffsNewestFirst.stream().collect(Collectors.groupingBy(PracticalSignOffEntity::getModuleId));
		this.settings = settings;
		this.now = now;
	}

	/** The module's latest RECORDED (not voided) sign-off, if any. */
	Optional<PracticalSignOffEntity> latestSignOff(UUID moduleId) {
		return this.signOffs.getOrDefault(moduleId, List.of())
			.stream()
			.filter(signOff -> signOff.getStatus() == PracticalSignOffStatus.RECORDED)
			.findFirst();
	}

	/** Whether the module has a RECORDED, COMPETENT sign-off. */
	boolean signedOff(UUID moduleId) {
		return this.signOffs.getOrDefault(moduleId, List.of())
			.stream()
			.anyMatch(PracticalSignOffEntity::isRecordedCompetent);
	}

	List<String> viewedLessonIds(UUID moduleId) {
		return this.views.getOrDefault(moduleId, List.of()).stream().map(LessonViewEntity::getLessonId).toList();
	}

	List<QuizAttemptEntity> attempts(UUID moduleId) {
		return this.attempts.getOrDefault(moduleId, List.of());
	}

	/** The ISSUED attempt of the module, if any, whether or not its expiry has passed. */
	Optional<QuizAttemptEntity> issued(UUID moduleId) {
		return attempts(moduleId).stream().filter(attempt -> attempt.getStatus() == QuizAttemptStatus.ISSUED).findFirst();
	}

	/** The ISSUED attempt that can still be submitted: its expiry has not passed. */
	Optional<QuizAttemptEntity> open(UUID moduleId) {
		return issued(moduleId).filter(attempt -> this.now.isBefore(attempt.getExpiresAt()));
	}

	/** Whether the module's completion is due for a refresher, so its quiz may be taken again (Q6). */
	boolean refresherDue(UUID moduleId) {
		return this.refresherDue.contains(moduleId);
	}

	/** Whether a counted, not voided attempt of the module has PASSED. */
	boolean passed(UUID moduleId) {
		return attempts(moduleId).stream().anyMatch(QuizAttemptEntity::isCountedPass);
	}

	/** SUBMITTED, not VOIDED attempts, every version together (Q3). */
	List<QuizAttemptEntity> submitted(UUID moduleId) {
		List<QuizAttemptEntity> submitted = new ArrayList<>(attempts(moduleId).stream()
			.filter(attempt -> attempt.getStatus() == QuizAttemptStatus.SUBMITTED)
			.toList());
		submitted.sort(Comparator.comparing(attempt -> java.util.Objects.requireNonNull(attempt.getReceivedAt())));
		return submitted;
	}

	/**
	 * The FAILED attempts since the latest counted pass, oldest first: what the retake rules count
	 * (Q3).
	 */
	private List<QuizAttemptEntity> failuresSinceLastPass(UUID moduleId) {
		List<QuizAttemptEntity> failures = new ArrayList<>();
		for (QuizAttemptEntity attempt : submitted(moduleId)) {
			if (attempt.isCountedPass()) {
				failures.clear();
			}
			else if (attempt.getOutcome() == QuizOutcome.FAILED) {
				failures.add(attempt);
			}
		}
		return failures;
	}

	/**
	 * Attempts left before the retake wait (Q3, decided: "3 retakes, then a 24-hour wait"): the first
	 * attempt and {@code quizRetakeLimit} retakes make a round; 0 while the wait after a round that
	 * all FAILED runs. Null while there is no limit.
	 */
	@Nullable Integer attemptsRemaining(UUID moduleId) {
		Integer limit = this.settings.getQuizRetakeLimit();
		if (limit == null) {
			return null;
		}
		int round = limit + 1;
		int failed = failuresSinceLastPass(moduleId).size();
		if (failed > 0 && failed % round == 0) {
			return (waitUntil(moduleId) == null) ? round : 0;
		}
		return round - failed % round;
	}

	/**
	 * When the retake wait ends, while it runs (Q3): {@code quizRetakeWaitHours} after the last
	 * FAILED attempt of a round that all FAILED; then a new round starts. Null when no wait applies
	 * now, and always without a limit or with no wait.
	 */
	@Nullable Instant waitUntil(UUID moduleId) {
		Integer limit = this.settings.getQuizRetakeLimit();
		if (limit == null || this.settings.getQuizRetakeWaitHours() == 0) {
			return null;
		}
		List<QuizAttemptEntity> failures = failuresSinceLastPass(moduleId);
		if (failures.isEmpty() || failures.size() % (limit + 1) != 0) {
			return null;
		}
		Instant until = java.util.Objects.requireNonNull(failures.getLast().getReceivedAt())
			.plus(Duration.ofHours(this.settings.getQuizRetakeWaitHours()));
		return until.isAfter(this.now) ? until : null;
	}

	Optional<TrainingCompletionEntity> completion(UUID moduleId) {
		return Optional.ofNullable(this.completions.get(moduleId));
	}

	/**
	 * The provider's progress in the module (training.yaml MyTrainingProgress), against its current
	 * content (or, for a retired module, the version they are finishing).
	 */
	MyTrainingProgressView progress(UUID moduleId, TrainingModuleContent content) {
		List<String> viewed = viewedLessonIds(moduleId);
		boolean hasQuiz = content.quiz() != null;
		boolean passed = passed(moduleId);
		MyTrainingProgressView.QuizProgress quiz = null;
		if (hasQuiz) {
			List<QuizAttemptEntity> submitted = submitted(moduleId);
			quiz = new MyTrainingProgressView.QuizProgress(passed, submitted.size(),
					submitted.isEmpty() ? null : submitted.getLast().getOutcome(),
					open(moduleId)
						.map(attempt -> new MyTrainingProgressView.OpenAttempt(attempt.id(), attempt.getModuleVersion(),
								attempt.getExpiresAt()))
						.orElse(null),
					attemptsRemaining(moduleId), waitUntil(moduleId));
		}
		Optional<TrainingCompletionEntity> completion = completion(moduleId);
		TrainingProgressStatus status;
		if (completion.isPresent()) {
			status = TrainingProgressStatus.COMPLETED;
		}
		else if (viewed.isEmpty() && attempts(moduleId).isEmpty()) {
			status = TrainingProgressStatus.NOT_STARTED;
		}
		else if (content.practicalSignOffRequired() && (passed || !hasQuiz) && !signedOff(moduleId)) {
			status = TrainingProgressStatus.AWAITING_SIGN_OFF;
		}
		else {
			status = TrainingProgressStatus.IN_PROGRESS;
		}
		MyTrainingProgressView.SignOffSummary signOff = latestSignOff(moduleId)
			.map(latest -> new MyTrainingProgressView.SignOffSummary(latest.getOutcome(), latest.getAssessedOn()))
			.orElse(null);
		return new MyTrainingProgressView(moduleId, status, viewed, quiz, signOff,
				completion.map(TrainingCompletionEntity::getCompletedAt).orElse(null),
				refresherDue(moduleId) ? Boolean.TRUE : null);
	}

}
