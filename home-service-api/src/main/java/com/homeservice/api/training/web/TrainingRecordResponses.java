package com.homeservice.api.training.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.training.AdminQuizAttemptView;
import com.homeservice.api.training.PracticalSignOffStatus;
import com.homeservice.api.training.PracticalSignOffView;
import com.homeservice.api.training.ProviderTrainingRecordView;
import com.homeservice.api.training.QuizAttemptStatus;
import com.homeservice.api.training.QuizOutcome;
import com.homeservice.api.training.SignOffOutcome;
import com.homeservice.api.training.TrainingCompletionStatus;
import com.homeservice.api.training.TrainingCompletionView;
import com.homeservice.api.training.TrainingProgressStatus;
import com.homeservice.api.training.TrainingSignOffQueueView;
import com.homeservice.api.training.web.CertificationResponses.CertificationAwardResponse;
import com.homeservice.api.training.web.CertificationResponses.TrainingActorResponse;
import com.homeservice.api.training.web.CertificationResponses.TrainingModuleRefResponse;

/** The staff training record bodies of training.yaml, mapped from the services' views. */
final class TrainingRecordResponses {

	private TrainingRecordResponses() {
	}

	/** training.yaml PracticalSignOff. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PracticalSignOffResponse(UUID id, UUID providerId, UUID moduleId, String moduleCode, int moduleVersion,
			SignOffOutcome outcome, LocalDate assessedOn, TrainingActorResponse trainer, Instant recordedAt,
			@Nullable String note, PracticalSignOffStatus status, @Nullable TrainingActorResponse voidedBy,
			@Nullable Instant voidedAt, @Nullable String voidReason) {

		static PracticalSignOffResponse from(PracticalSignOffView view) {
			return new PracticalSignOffResponse(view.id(), view.providerId(), view.moduleId(), view.moduleCode(),
					view.moduleVersion(), view.outcome(), view.assessedOn(),
					java.util.Objects.requireNonNull(TrainingActorResponse.from(view.trainer())), view.recordedAt(),
					view.note(), view.status(), TrainingActorResponse.from(view.voidedBy()), view.voidedAt(),
					view.voidReason());
		}

		@Override
		public String toString() {
			return "PracticalSignOffResponse[id=" + this.id + "]";
		}

	}

	/** training.yaml AdminQuizAnswer. */
	record AdminQuizAnswerResponse(String questionId, List<String> optionIds, boolean correct) {
	}

	/** training.yaml AdminQuizSubmission. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminQuizSubmissionResponse(Instant receivedAt, String language, QuizOutcome outcome, int correctCount,
			int questionCount, int passMarkPercent, boolean countsTowardCompletion,
			List<AdminQuizAnswerResponse> answers, @Nullable Instant deviceStartedAt,
			@Nullable Instant deviceCompletedAt, @Nullable Boolean takenOffline) {

		static @Nullable AdminQuizSubmissionResponse from(AdminQuizAttemptView.@Nullable Submission view) {
			return (view == null) ? null
					: new AdminQuizSubmissionResponse(view.receivedAt(), view.language(), view.outcome(),
							view.correctCount(), view.questionCount(), view.passMarkPercent(),
							view.countsTowardCompletion(),
							view.answers()
								.stream()
								.map(answer -> new AdminQuizAnswerResponse(answer.questionId(), answer.optionIds(),
										answer.correct()))
								.toList(),
							view.deviceStartedAt(), view.deviceCompletedAt(), view.takenOffline());
		}

	}

	/** training.yaml AdminQuizAttempt. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminQuizAttemptResponse(UUID id, UUID providerId, UUID moduleId, String moduleCode, int version,
			QuizAttemptStatus status, Instant issuedAt, Instant expiresAt, @Nullable AdminQuizSubmissionResponse submission,
			@Nullable TrainingActorResponse voidedBy, @Nullable Instant voidedAt, @Nullable String voidReason) {

		static AdminQuizAttemptResponse from(AdminQuizAttemptView view) {
			return new AdminQuizAttemptResponse(view.id(), view.providerId(), view.moduleId(), view.moduleCode(),
					view.version(), view.status(), view.issuedAt(), view.expiresAt(),
					AdminQuizSubmissionResponse.from(view.submission()), TrainingActorResponse.from(view.voidedBy()),
					view.voidedAt(), view.voidReason());
		}

		@Override
		public String toString() {
			return "AdminQuizAttemptResponse[id=" + this.id + "]";
		}

	}

	/** training.yaml AdminQuizAttemptPage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminQuizAttemptPageResponse(List<AdminQuizAttemptResponse> items, @Nullable String nextCursor) {

		static AdminQuizAttemptPageResponse from(AdminQuizAttemptView.Page page) {
			return new AdminQuizAttemptPageResponse(page.items().stream().map(AdminQuizAttemptResponse::from).toList(),
					page.nextCursor());
		}

	}

	/** training.yaml TrainingSignOffQueueItem. */
	record TrainingSignOffQueueItemResponse(UUID providerId, String providerReference, String providerFullName,
			ProviderStatus providerStatus, TrainingModuleRefResponse module, Instant waitingSince) {

		@Override
		public String toString() {
			return "TrainingSignOffQueueItemResponse[providerId=" + this.providerId + "]";
		}

	}

	/** training.yaml TrainingSignOffQueuePage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TrainingSignOffQueuePageResponse(List<TrainingSignOffQueueItemResponse> items, @Nullable String nextCursor) {

		static TrainingSignOffQueuePageResponse from(TrainingSignOffQueueView page) {
			return new TrainingSignOffQueuePageResponse(page.items()
				.stream()
				.map(item -> new TrainingSignOffQueueItemResponse(item.providerId(), item.providerReference(),
						item.providerFullName(), item.providerStatus(), TrainingModuleRefResponse.from(item.module()),
						item.waitingSince()))
				.toList(), page.nextCursor());
		}

	}

	/** training.yaml TrainingCompletion. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TrainingCompletionResponse(UUID id, UUID moduleId, TrainingCompletionStatus status, Instant completedAt,
			@Nullable UUID attemptId, @Nullable UUID signOffId, @Nullable Instant withdrawnAt) {

		static @Nullable TrainingCompletionResponse from(@Nullable TrainingCompletionView view) {
			return (view == null) ? null
					: new TrainingCompletionResponse(view.id(), view.moduleId(), view.status(), view.completedAt(),
							view.attemptId(), view.signOffId(), view.withdrawnAt());
		}

	}

	/** training.yaml AdminSignOffSummary. */
	record AdminSignOffSummaryResponse(UUID signOffId, SignOffOutcome outcome, LocalDate assessedOn) {
	}

	/** training.yaml AdminModuleProgress. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminModuleProgressResponse(TrainingModuleRefResponse module, TrainingProgressStatus status,
			int viewedLessonCount, int attemptsSubmitted, int attemptsExpired, @Nullable UUID openAttemptId,
			@Nullable QuizOutcome latestOutcome, @Nullable AdminSignOffSummaryResponse latestSignOff,
			@Nullable TrainingCompletionResponse completion) {

		static AdminModuleProgressResponse from(ProviderTrainingRecordView.ModuleProgress view) {
			ProviderTrainingRecordView.SignOffSummary signOff = view.latestSignOff();
			return new AdminModuleProgressResponse(TrainingModuleRefResponse.from(view.module()), view.status(),
					view.viewedLessonCount(), view.attemptsSubmitted(), view.attemptsExpired(), view.openAttemptId(),
					view.latestOutcome(),
					(signOff == null) ? null
							: new AdminSignOffSummaryResponse(signOff.signOffId(), signOff.outcome(), signOff.assessedOn()),
					TrainingCompletionResponse.from(view.completion()));
		}

	}

	/** training.yaml TrainingProviderRef. */
	record TrainingProviderRefResponse(UUID id, String reference, String fullName, ProviderStatus status) {

		@Override
		public String toString() {
			return "TrainingProviderRefResponse[id=" + this.id + "]";
		}

	}

	/** training.yaml ProviderSkillLevel. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderSkillLevelResponse(String skillCode, @Nullable String certificationLevel) {
	}

	/** training.yaml ProviderTrainingRecord. */
	record ProviderTrainingRecordResponse(TrainingProviderRefResponse provider, List<AdminModuleProgressResponse> modules,
			List<PracticalSignOffResponse> signOffs, List<CertificationAwardResponse> awards,
			List<ProviderSkillLevelResponse> skills) {

		static ProviderTrainingRecordResponse from(ProviderTrainingRecordView view) {
			ProviderTrainingRecordView.Provider provider = view.provider();
			return new ProviderTrainingRecordResponse(
					new TrainingProviderRefResponse(provider.id(), provider.reference(), provider.fullName(),
							provider.status()),
					view.modules().stream().map(AdminModuleProgressResponse::from).toList(),
					view.signOffs().stream().map(PracticalSignOffResponse::from).toList(),
					view.awards().stream().map(CertificationAwardResponse::from).toList(),
					view.skills()
						.stream()
						.map(skill -> new ProviderSkillLevelResponse(skill.skillCode(), skill.certificationLevel()))
						.toList());
		}

	}

}
