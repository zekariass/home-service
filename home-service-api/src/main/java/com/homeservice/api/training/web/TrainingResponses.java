package com.homeservice.api.training.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.training.CertificationLevelRef;
import com.homeservice.api.training.MyQuizAttemptView;
import com.homeservice.api.training.MyTrainingModuleContentView;
import com.homeservice.api.training.MyTrainingModuleSummaryView;
import com.homeservice.api.training.MyTrainingModuleView;
import com.homeservice.api.training.MyTrainingPackageView;
import com.homeservice.api.training.MyTrainingProgressView;
import com.homeservice.api.training.TrainingActorView;
import com.homeservice.api.training.TrainingContentFileView;
import com.homeservice.api.training.TrainingModuleContent;
import com.homeservice.api.training.TrainingModulePage;
import com.homeservice.api.training.TrainingModuleStatus;
import com.homeservice.api.training.TrainingModuleSummaryView;
import com.homeservice.api.training.TrainingModuleVersionView;
import com.homeservice.api.training.TrainingModuleView;
import com.homeservice.api.training.TrainingSettingsView;
import com.homeservice.api.training.TrainingText;

/**
 * The response bodies of training.yaml, mapped from the services' views. Provider responses (the
 * {@code My*} records) are built only from provider views, which carry no answer key.
 */
final class TrainingResponses {

	private TrainingResponses() {
	}

	/** training.yaml AdminTrainingModule. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminTrainingModuleResponse(UUID id, String code, TrainingModuleStatus status, long lockVersion,
			TrainingModuleContent draft, boolean draftChangedSincePublication, @Nullable Integer currentVersion,
			List<TrainingModuleView.VersionSummary> versions, List<TrainingContentFileView> files,
			List<CertificationLevelRef> requiredBy, @Nullable Instant retiredAt, @Nullable TrainingActorView retiredBy,
			@Nullable String retirementReason, Instant createdAt, Instant updatedAt) {

		static AdminTrainingModuleResponse from(TrainingModuleView view) {
			return new AdminTrainingModuleResponse(view.id(), view.code(), view.status(), view.lockVersion(),
					view.draft(), view.draftChangedSincePublication(), view.currentVersion(), view.versions(),
					view.files(), view.requiredBy(), view.retiredAt(), view.retiredBy(), view.retirementReason(),
					view.createdAt(), view.updatedAt());
		}

		@Override
		public String toString() {
			return "AdminTrainingModuleResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** training.yaml AdminTrainingModuleSummary. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminTrainingModuleSummaryResponse(UUID id, String code, TrainingModuleStatus status,
			List<TrainingText> names, List<String> categoryCodes, List<String> languages,
			boolean practicalSignOffRequired, boolean hasQuiz, @Nullable Integer currentVersion,
			@Nullable Instant publishedAt, boolean draftChangedSincePublication, Instant updatedAt) {

		static AdminTrainingModuleSummaryResponse from(TrainingModuleSummaryView view) {
			return new AdminTrainingModuleSummaryResponse(view.id(), view.code(), view.status(), view.names(),
					view.categoryCodes(), view.languages(), view.practicalSignOffRequired(), view.hasQuiz(),
					view.currentVersion(), view.publishedAt(), view.draftChangedSincePublication(), view.updatedAt());
		}

	}

	/** training.yaml AdminTrainingModulePage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminTrainingModulePageResponse(List<AdminTrainingModuleSummaryResponse> items, @Nullable String nextCursor) {

		static AdminTrainingModulePageResponse from(TrainingModulePage page) {
			return new AdminTrainingModulePageResponse(
					page.items().stream().map(AdminTrainingModuleSummaryResponse::from).toList(), page.nextCursor());
		}

	}

	/** training.yaml AdminTrainingModuleVersion, with its answer keys (staff only). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminTrainingModuleVersionResponse(UUID moduleId, String code, int version, Instant publishedAt,
			TrainingActorView publishedBy, List<String> reviewedLanguages, @Nullable Integer passMarkPercent,
			TrainingModuleContent content) {

		static AdminTrainingModuleVersionResponse from(TrainingModuleVersionView view) {
			return new AdminTrainingModuleVersionResponse(view.moduleId(), view.code(), view.version(),
					view.publishedAt(), view.publishedBy(), view.reviewedLanguages(), view.passMarkPercent(),
					view.content());
		}

	}

	/** training.yaml TrainingSettings. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TrainingSettingsResponse(int quizPassMarkPercent, @Nullable Integer quizRetakeLimit, int quizRetakeWaitHours,
			int quizAttemptExpiryHours, boolean offlineAttemptsCount, int onlineSubmissionWindowMinutes,
			@Nullable Integer certificationGraceDays, @Nullable List<String> certificationLanguages,
			boolean illustrative) {

		static TrainingSettingsResponse from(TrainingSettingsView view) {
			return new TrainingSettingsResponse(view.quizPassMarkPercent(), view.quizRetakeLimit(),
					view.quizRetakeWaitHours(), view.quizAttemptExpiryHours(), view.offlineAttemptsCount(),
					view.onlineSubmissionWindowMinutes(), view.certificationGraceDays(), view.certificationLanguages(),
					view.illustrative());
		}

	}

	/** training.yaml MyTrainingProgress. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyTrainingProgressResponse(UUID moduleId, com.homeservice.api.training.TrainingProgressStatus status,
			List<String> viewedLessonIds, MyTrainingProgressView.@Nullable QuizProgress quiz,
			MyTrainingProgressView.@Nullable SignOffSummary latestSignOff, @Nullable Instant completedAt,
			@Nullable Boolean refresherDue) {

		static MyTrainingProgressResponse from(MyTrainingProgressView view) {
			return new MyTrainingProgressResponse(view.moduleId(), view.status(), view.viewedLessonIds(), view.quiz(),
					view.latestSignOff(), view.completedAt(), view.refresherDue());
		}

	}

	/** training.yaml MyTrainingModuleSummary. */
	record MyTrainingModuleSummaryResponse(UUID moduleId, String code, List<TrainingText> names,
			List<String> categoryCodes, int currentVersion, List<String> languages, boolean practicalSignOffRequired,
			boolean hasQuiz, int lessonCount, List<MyTrainingModuleSummaryView.DownloadSize> downloadSizes,
			List<String> relevantSkillCodes, MyTrainingProgressResponse progress) {

		static MyTrainingModuleSummaryResponse from(MyTrainingModuleSummaryView view) {
			return new MyTrainingModuleSummaryResponse(view.moduleId(), view.code(), view.names(), view.categoryCodes(),
					view.currentVersion(), view.languages(), view.practicalSignOffRequired(), view.hasQuiz(),
					view.lessonCount(), view.downloadSizes(), view.relevantSkillCodes(),
					MyTrainingProgressResponse.from(view.progress()));
		}

	}

	/** training.yaml MyTrainingModuleList. */
	record MyTrainingModuleListResponse(List<MyTrainingModuleSummaryResponse> items) {

		static MyTrainingModuleListResponse from(List<MyTrainingModuleSummaryView> views) {
			return new MyTrainingModuleListResponse(views.stream().map(MyTrainingModuleSummaryResponse::from).toList());
		}

	}

	/** training.yaml MyTrainingModule: content without answer keys. */
	record MyTrainingModuleResponse(MyTrainingModuleContentView content, List<String> languages,
			MyTrainingProgressResponse progress) {

		static MyTrainingModuleResponse from(MyTrainingModuleView view) {
			return new MyTrainingModuleResponse(view.content(), view.languages(),
					MyTrainingProgressResponse.from(view.progress()));
		}

	}

	/** training.yaml MyTrainingModulePackage. Its URLs are secrets: sent with no-store, never logged. */
	record MyTrainingModulePackageResponse(MyTrainingModuleContentView content,
			List<MyTrainingPackageView.PackageFile> files, long totalBytes, Instant generatedAt) {

		static MyTrainingModulePackageResponse from(MyTrainingPackageView view) {
			return new MyTrainingModulePackageResponse(view.content(), view.files(), view.totalBytes(),
					view.generatedAt());
		}

		@Override
		public String toString() {
			return "MyTrainingModulePackageResponse[files=" + this.files.size() + "]";
		}

	}

	/** training.yaml MyQuizAttempt: the outcome only, never the correct count (Q9). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyQuizAttemptResponse(UUID attemptId, UUID moduleId, int version,
			com.homeservice.api.training.QuizAttemptStatus status, Instant issuedAt, Instant expiresAt,
			MyQuizAttemptView.@Nullable Result result) {

		static MyQuizAttemptResponse from(MyQuizAttemptView view) {
			return new MyQuizAttemptResponse(view.attemptId(), view.moduleId(), view.version(), view.status(),
					view.issuedAt(), view.expiresAt(), view.result());
		}

	}

}
