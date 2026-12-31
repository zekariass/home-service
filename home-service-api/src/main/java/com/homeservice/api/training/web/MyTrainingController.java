package com.homeservice.api.training.web;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.training.MyCertificationService;
import com.homeservice.api.training.MyTrainingService;
import com.homeservice.api.training.web.CertificationResponses.MyCertificationListResponse;
import com.homeservice.api.training.web.TrainingRequests.MyLessonView;
import com.homeservice.api.training.web.TrainingRequests.MyLessonViewsInput;
import com.homeservice.api.training.web.TrainingRequests.MyQuizAttemptInput;
import com.homeservice.api.training.web.TrainingRequests.MyQuizSubmissionInput;
import com.homeservice.api.training.web.TrainingRequests.MyTrainingDownloadInput;
import com.homeservice.api.training.web.TrainingResponses.MyQuizAttemptResponse;
import com.homeservice.api.training.web.TrainingResponses.MyTrainingModuleListResponse;
import com.homeservice.api.training.web.TrainingResponses.MyTrainingModulePackageResponse;
import com.homeservice.api.training.web.TrainingResponses.MyTrainingModuleResponse;
import com.homeservice.api.training.web.TrainingResponses.MyTrainingProgressResponse;

/**
 * The provider app's academy (training.yaml {@code /api/v1/provider/training/...}, P1.T2).
 * Providers only: a customer or staff token is answered with 403. The market is the account's,
 * entered by the identity module's market filter.
 */
@RestController
@RequestMapping("/api/v1/provider/training")
class MyTrainingController {

	private final MyTrainingService training;

	private final MyCertificationService certifications;

	MyTrainingController(MyTrainingService training, MyCertificationService certifications) {
		this.training = training;
		this.certifications = certifications;
	}

	@GetMapping("/certifications")
	MyCertificationListResponse listMyCertifications() {
		return MyCertificationListResponse.from(this.certifications.list(TrainingCallers.providerAccount()));
	}

	@GetMapping("/modules")
	MyTrainingModuleListResponse listMyTrainingModules(@RequestParam(required = false) @Nullable String categoryCode) {
		return MyTrainingModuleListResponse.from(this.training.modules(TrainingCallers.providerAccount(), categoryCode));
	}

	@GetMapping("/modules/{moduleId}")
	MyTrainingModuleResponse getMyTrainingModule(@PathVariable UUID moduleId,
			@RequestParam(required = false) @Pattern(regexp = TrainingRequests.LANGUAGE) @Nullable String language) {
		return MyTrainingModuleResponse
			.from(this.training.module(TrainingCallers.providerAccount(), moduleId, language));
	}

	@PostMapping("/modules/{moduleId}/downloads")
	MyTrainingModulePackageResponse createMyTrainingModuleDownload(@PathVariable UUID moduleId,
			@Valid @RequestBody MyTrainingDownloadInput body, HttpServletResponse response) {
		UUID account = TrainingCallers.providerAccount();
		return TrainingCallers.noStore(response, MyTrainingModulePackageResponse
			.from(this.training.download(account, moduleId, body.version(), body.language())));
	}

	@PostMapping("/modules/{moduleId}/lesson-views")
	MyTrainingProgressResponse recordMyLessonViews(@PathVariable UUID moduleId,
			@Valid @RequestBody MyLessonViewsInput body) {
		UUID account = TrainingCallers.providerAccount();
		return MyTrainingProgressResponse.from(this.training.recordLessonViews(account, moduleId, body.version(),
				body.lessons().stream().map(MyLessonView::toViewedLesson).toList()));
	}

	@PostMapping("/modules/{moduleId}/quiz-attempts")
	@ResponseStatus(HttpStatus.CREATED)
	MyQuizAttemptResponse issueMyQuizAttempt(@PathVariable UUID moduleId,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody MyQuizAttemptInput body) {
		UUID account = TrainingCallers.providerAccount();
		return MyQuizAttemptResponse.from(this.training.issueAttempt(account, moduleId, body.version(),
				TrainingCallers.idempotencyKey(idempotencyKey)));
	}

	@GetMapping("/quiz-attempts/{attemptId}")
	MyQuizAttemptResponse getMyQuizAttempt(@PathVariable UUID attemptId) {
		return MyQuizAttemptResponse.from(this.training.attempt(TrainingCallers.providerAccount(), attemptId));
	}

	@PutMapping("/quiz-attempts/{attemptId}/submission")
	MyQuizAttemptResponse submitMyQuizAttempt(@PathVariable UUID attemptId,
			@Valid @RequestBody MyQuizSubmissionInput body) {
		UUID account = TrainingCallers.providerAccount();
		return MyQuizAttemptResponse.from(this.training.submit(account, attemptId, body.toSubmission()));
	}

}
