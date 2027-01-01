package com.homeservice.api.training.web;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.InvalidTrainingRequestException;
import com.homeservice.api.training.NewTrainingModule;
import com.homeservice.api.training.TrainingLibraryService;
import com.homeservice.api.training.TrainingModuleCodeTakenException;
import com.homeservice.api.training.TrainingModuleStatus;
import com.homeservice.api.training.web.TrainingRequests.TrainingModuleCreateInput;
import com.homeservice.api.training.web.TrainingRequests.TrainingModuleDraftInput;
import com.homeservice.api.training.web.TrainingRequests.TrainingModulePublicationInput;
import com.homeservice.api.training.web.TrainingRequests.TrainingModuleRetirementInput;
import com.homeservice.api.training.web.TrainingResponses.AdminTrainingModulePageResponse;
import com.homeservice.api.training.web.TrainingResponses.AdminTrainingModuleResponse;
import com.homeservice.api.training.web.TrainingResponses.AdminTrainingModuleVersionResponse;

/**
 * The module library in Admin (training.yaml {@code /api/v1/admin/training/modules}, P1.T3).
 * Content files ({@code .../content-files}) arrive with P1.T1c.
 */
@RestController
@RequestMapping("/api/v1/admin/training/modules")
class AdminTrainingModuleController {

	private final TrainingLibraryService library;

	private final TrainingCallers callers;

	AdminTrainingModuleController(TrainingLibraryService library, TrainingCallers callers) {
		this.library = library;
		this.callers = callers;
	}

	@GetMapping
	AdminTrainingModulePageResponse listAdminTrainingModules(
			@RequestParam(required = false) @Nullable List<TrainingModuleStatus> status,
			@RequestParam(required = false) @Nullable String categoryCode,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(TrainingCallers.VIEW_MODULES);
		if (status != null && new HashSet<>(status).size() != status.size()) {
			throw new InvalidTrainingRequestException("status has duplicate items");
		}
		return AdminTrainingModulePageResponse
			.from(this.library.list(status, categoryCode, cursor, TrainingCallers.limit(limit)));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	AdminTrainingModuleResponse createAdminTrainingModule(@Valid @RequestBody TrainingModuleCreateInput body) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_MODULES, TrainingCallers.VIEW_MODULES);
		if (new HashSet<>(body.categoryCodes()).size() != body.categoryCodes().size()) {
			throw new InvalidTrainingRequestException("categoryCodes has duplicate items");
		}
		NewTrainingModule input = new NewTrainingModule(body.code(), body.names(), body.categoryCodes(),
				body.practicalSignOffRequired());
		try {
			return AdminTrainingModuleResponse.from(this.library.create(input, actor));
		}
		catch (DataIntegrityViolationException ex) {
			// A concurrent request created the code first: answer as the code check does.
			UUID existing = this.library.findIdByCode(body.code()).orElseThrow(() -> ex);
			throw new TrainingModuleCodeTakenException(existing);
		}
	}

	@GetMapping("/{moduleId}")
	AdminTrainingModuleResponse getAdminTrainingModule(@PathVariable UUID moduleId) {
		this.callers.staff(TrainingCallers.VIEW_MODULES);
		return AdminTrainingModuleResponse.from(this.library.get(moduleId));
	}

	@PutMapping("/{moduleId}/draft")
	AdminTrainingModuleResponse replaceAdminTrainingModuleDraft(@PathVariable UUID moduleId,
			@Valid @RequestBody TrainingModuleDraftInput body) {
		Actor actor = this.callers.staff(TrainingCallers.MANAGE_MODULES, TrainingCallers.VIEW_MODULES);
		return AdminTrainingModuleResponse
			.from(this.library.replaceDraft(moduleId, body.lockVersion(), body.content(), actor));
	}

	@PostMapping("/{moduleId}/publication")
	AdminTrainingModuleResponse publishAdminTrainingModule(@PathVariable UUID moduleId,
			@Valid @RequestBody TrainingModulePublicationInput body) {
		Actor actor = this.callers.staff(TrainingCallers.PUBLISH_MODULES, TrainingCallers.VIEW_MODULES);
		List<String> reviewed = (body.reviewedLanguages() == null) ? List.of() : body.reviewedLanguages();
		if (new HashSet<>(reviewed).size() != reviewed.size()) {
			throw new InvalidTrainingRequestException("reviewedLanguages has duplicate items");
		}
		return AdminTrainingModuleResponse
			.from(this.library.publish(moduleId, body.lockVersion(), body.note(), reviewed, actor));
	}

	@PostMapping("/{moduleId}/retirement")
	AdminTrainingModuleResponse retireAdminTrainingModule(@PathVariable UUID moduleId,
			@Valid @RequestBody TrainingModuleRetirementInput body) {
		Actor actor = this.callers.staff(TrainingCallers.PUBLISH_MODULES, TrainingCallers.VIEW_MODULES);
		return AdminTrainingModuleResponse.from(this.library.retire(moduleId, body.lockVersion(), body.reason(), actor));
	}

	@GetMapping("/{moduleId}/versions/{version}")
	AdminTrainingModuleVersionResponse getAdminTrainingModuleVersion(@PathVariable UUID moduleId,
			@PathVariable @Min(1) int version) {
		this.callers.staff(TrainingCallers.VIEW_MODULES);
		return AdminTrainingModuleVersionResponse.from(this.library.version(moduleId, version));
	}

}
