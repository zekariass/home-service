package com.homeservice.api.training.web;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.CertificationAwardService;
import com.homeservice.api.training.CertificationAwardStatus;
import com.homeservice.api.training.CertificationPathLevelInput;
import com.homeservice.api.training.CertificationPathService;
import com.homeservice.api.training.InvalidTrainingRequestException;
import com.homeservice.api.training.web.CertificationResponses.CertificationAwardPageResponse;
import com.homeservice.api.training.web.CertificationResponses.CertificationPathChangeListResponse;
import com.homeservice.api.training.web.CertificationResponses.CertificationPathChangeResponse;
import com.homeservice.api.training.web.CertificationResponses.CertificationAwardResponse;
import com.homeservice.api.training.web.CertificationResponses.CertificationPathListResponse;
import com.homeservice.api.training.web.CertificationResponses.CertificationPathResponse;
import com.homeservice.api.training.web.TrainingRequests.CertificationPathInput;
import com.homeservice.api.training.web.TrainingRequests.TrainingReasonInput;

/**
 * Certification paths, their changes (Q1 maker-checker) and awards in Admin (training.yaml
 * {@code /api/v1/admin/training/certification-paths}, {@code .../certification-path-changes} and
 * {@code .../certification-awards}, P1.T3).
 */
@RestController
class AdminCertificationController {

	private final CertificationPathService paths;

	private final CertificationAwardService awards;

	private final TrainingCallers callers;

	AdminCertificationController(CertificationPathService paths, CertificationAwardService awards,
			TrainingCallers callers) {
		this.paths = paths;
		this.awards = awards;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/training/certification-paths")
	CertificationPathListResponse listAdminCertificationPaths() {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return CertificationPathListResponse.from(this.paths.list());
	}

	@PutMapping("/api/v1/admin/training/certification-paths/{skillCode}")
	@ResponseStatus(HttpStatus.ACCEPTED)
	CertificationPathChangeResponse replaceAdminCertificationPath(
			@PathVariable @Pattern(regexp = TrainingRequests.CODE) String skillCode,
			@Valid @RequestBody CertificationPathInput body) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_CERTIFICATION_PATHS, TrainingCallers.VIEW_RECORDS);
		List<CertificationPathLevelInput> levels = body.levels()
			.stream()
			.map(level -> {
				if (new HashSet<>(level.requiredModuleIds()).size() != level.requiredModuleIds().size()) {
					throw new InvalidTrainingRequestException("requiredModuleIds has duplicate items");
				}
				return new CertificationPathLevelInput(level.levelCode(), level.requiredModuleIds(),
						level.validForMonths());
			})
			.toList();
		return CertificationPathChangeResponse
			.from(this.paths.propose(skillCode, body.lockVersion(), levels, body.note(), actor));
	}

	@GetMapping("/api/v1/admin/training/certification-path-changes")
	CertificationPathChangeListResponse listAdminCertificationPathChanges() {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return CertificationPathChangeListResponse.from(this.paths.pendingChanges());
	}

	@PostMapping("/api/v1/admin/training/certification-path-changes/{changeId}/approval")
	CertificationPathResponse approveAdminCertificationPathChange(@PathVariable UUID changeId) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_CERTIFICATION_PATHS, TrainingCallers.VIEW_RECORDS);
		return CertificationPathResponse.from(this.paths.approve(changeId, actor));
	}

	@PostMapping("/api/v1/admin/training/certification-path-changes/{changeId}/rejection")
	CertificationPathChangeResponse rejectAdminCertificationPathChange(@PathVariable UUID changeId,
			@Valid @RequestBody TrainingReasonInput body) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_CERTIFICATION_PATHS, TrainingCallers.VIEW_RECORDS);
		return CertificationPathChangeResponse.from(this.paths.reject(changeId, body.reason(), actor));
	}

	@GetMapping("/api/v1/admin/training/certification-awards")
	CertificationAwardPageResponse listAdminCertificationAwards(@RequestParam(required = false) @Nullable UUID providerId,
			@RequestParam(required = false) @Pattern(regexp = TrainingRequests.CODE) @Nullable String skillCode,
			@RequestParam(required = false) @Pattern(regexp = TrainingRequests.CODE) @Nullable String levelCode,
			@RequestParam(required = false) @Nullable List<CertificationAwardStatus> status,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		if (status != null && new HashSet<>(status).size() != status.size()) {
			throw new InvalidTrainingRequestException("status has duplicate items");
		}
		return CertificationAwardPageResponse.from(
				this.awards.list(providerId, skillCode, levelCode, status, cursor, TrainingCallers.limit(limit)));
	}

	@PostMapping("/api/v1/admin/training/certification-awards/{awardId}/revocation")
	CertificationAwardResponse revokeAdminCertificationAward(@PathVariable UUID awardId,
			@Valid @RequestBody TrainingReasonInput body) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_CERTIFICATIONS, TrainingCallers.VIEW_RECORDS);
		return CertificationAwardResponse.from(this.awards.revoke(awardId, body.reason(), actor));
	}

}
