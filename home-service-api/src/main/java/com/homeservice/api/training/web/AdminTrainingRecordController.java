package com.homeservice.api.training.web;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.TrainingRecordService;
import com.homeservice.api.training.TrainingSignOffService;
import com.homeservice.api.training.web.TrainingRecordResponses.AdminQuizAttemptPageResponse;
import com.homeservice.api.training.web.TrainingRecordResponses.AdminQuizAttemptResponse;
import com.homeservice.api.training.web.TrainingRecordResponses.PracticalSignOffResponse;
import com.homeservice.api.training.web.TrainingRecordResponses.ProviderTrainingRecordResponse;
import com.homeservice.api.training.web.TrainingRecordResponses.TrainingSignOffQueuePageResponse;
import com.homeservice.api.training.web.TrainingRequests.PracticalSignOffInput;
import com.homeservice.api.training.web.TrainingRequests.TrainingReasonInput;

/**
 * Providers' training records, practical sign-offs and voidings in Admin (training.yaml
 * {@code /api/v1/admin/training/sign-off-queue} and {@code .../providers/{providerId}/...}, P1.T3).
 */
@RestController
class AdminTrainingRecordController {

	private final TrainingRecordService records;

	private final TrainingSignOffService signOffs;

	private final TrainingCallers callers;

	AdminTrainingRecordController(TrainingRecordService records, TrainingSignOffService signOffs,
			TrainingCallers callers) {
		this.records = records;
		this.signOffs = signOffs;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/training/sign-off-queue")
	TrainingSignOffQueuePageResponse listAdminTrainingSignOffQueue(
			@RequestParam(required = false) @Nullable UUID moduleId,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return TrainingSignOffQueuePageResponse
			.from(this.records.queue(moduleId, cursor, TrainingCallers.limit(limit)));
	}

	@GetMapping("/api/v1/admin/training/providers/{providerId}")
	ProviderTrainingRecordResponse getAdminProviderTrainingRecord(@PathVariable UUID providerId) {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return ProviderTrainingRecordResponse.from(this.records.record(providerId));
	}

	@GetMapping("/api/v1/admin/training/providers/{providerId}/quiz-attempts")
	AdminQuizAttemptPageResponse listAdminProviderQuizAttempts(@PathVariable UUID providerId,
			@RequestParam(required = false) @Nullable UUID moduleId,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return AdminQuizAttemptPageResponse
			.from(this.records.attempts(providerId, moduleId, cursor, TrainingCallers.limit(limit)));
	}

	@PostMapping("/api/v1/admin/training/providers/{providerId}/quiz-attempts/{attemptId}/voiding")
	AdminQuizAttemptResponse voidAdminProviderQuizAttempt(@PathVariable UUID providerId, @PathVariable UUID attemptId,
			@Valid @RequestBody TrainingReasonInput body) {
		Actor staff = this.callers.staff(TrainingCallers.MANAGE_CERTIFICATIONS, TrainingCallers.VIEW_RECORDS);
		return AdminQuizAttemptResponse.from(this.signOffs.voidAttempt(providerId, attemptId, body.reason(), staff));
	}

	@PostMapping("/api/v1/admin/training/providers/{providerId}/practical-sign-offs")
	@ResponseStatus(HttpStatus.CREATED)
	PracticalSignOffResponse recordAdminPracticalSignOff(@PathVariable UUID providerId,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody PracticalSignOffInput body) {
		Actor trainer = this.callers.staff(TrainingCallers.RECORD_SIGN_OFFS, TrainingCallers.VIEW_RECORDS);
		return PracticalSignOffResponse.from(this.signOffs.record(providerId, body.moduleId(), body.outcome(),
				body.assessedOn(), body.note(), trainer, TrainingCallers.idempotencyKey(idempotencyKey)));
	}

	@PostMapping("/api/v1/admin/training/providers/{providerId}/practical-sign-offs/{signOffId}/voiding")
	PracticalSignOffResponse voidAdminPracticalSignOff(@PathVariable UUID providerId, @PathVariable UUID signOffId,
			@Valid @RequestBody TrainingReasonInput body) {
		Actor staff = this.callers.staff(TrainingCallers.RECORD_SIGN_OFFS, TrainingCallers.VIEW_RECORDS);
		return PracticalSignOffResponse.from(this.signOffs.voidSignOff(providerId, signOffId, body.reason(), staff));
	}

}
