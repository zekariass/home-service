package com.homeservice.api.provider.web;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.provider.NewProvider;
import com.homeservice.api.provider.NewProviderDocument;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderChanges;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentService;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderPipelineService;
import com.homeservice.api.provider.ProviderService;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.SkillEntry;
import com.homeservice.api.provider.StageOutcome;
import com.homeservice.api.provider.web.ProviderRequests.AdminProviderChanges;
import com.homeservice.api.provider.web.ProviderRequests.AdminProviderInput;
import com.homeservice.api.provider.web.ProviderRequests.AdminProviderSearch;
import com.homeservice.api.provider.web.ProviderRequests.CategoryActivationInput;
import com.homeservice.api.provider.web.ProviderRequests.GeoPointInput;
import com.homeservice.api.provider.web.ProviderRequests.ProviderActionReason;
import com.homeservice.api.provider.web.ProviderRequests.ProviderDocumentInput;
import com.homeservice.api.provider.web.ProviderRequests.ProviderSkillsInput;
import com.homeservice.api.provider.web.ProviderRequests.StageOutcomeInput;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderDocumentListResponse;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderDocumentResponse;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderPageResponse;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderEligibilityResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderHomeLocationResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderRequirementsResponse;
import com.homeservice.api.provider.web.StaffAccess.Caller;

/**
 * Staff operations on provider records in the market of the {@code X-Market} header (contract
 * {@code provider.yaml}, P1.B1): records, the pipeline, status changes, eligibility, the market's
 * requirements and a provider's documents. Responses with personal data are sent with
 * {@code Cache-Control: no-store}.
 */
@RestController
@RequestMapping("/api/v1/admin")
class AdminProviderController {

	/** The page size when none is asked for (booking.yaml Limit). */
	static final int DEFAULT_LIMIT = 50;

	private final ProviderService providers;

	private final ProviderPipelineService pipeline;

	private final ProviderEligibilityService eligibility;

	private final ProviderDocumentService documents;

	private final StaffAccess staff;

	AdminProviderController(ProviderService providers, ProviderPipelineService pipeline,
			ProviderEligibilityService eligibility, ProviderDocumentService documents, StaffAccess staff) {
		this.providers = providers;
		this.pipeline = pipeline;
		this.eligibility = eligibility;
		this.documents = documents;
		this.staff = staff;
	}

	@GetMapping("/providers")
	AdminProviderPageResponse listAdminProviders(@RequestParam(required = false) @Nullable List<ProviderStatus> status,
			@RequestParam(required = false) @Nullable PipelineStage stage,
			@RequestParam(required = false) @Nullable String categoryCode,
			@RequestParam(required = false) @Nullable String skill, @RequestParam(required = false) @Nullable UUID zoneId,
			@RequestParam(required = false) @Nullable String reference,
			@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminProviderPageResponse.from(this.providers.list(status, stage, categoryCode, skill, zoneId, reference,
				cursor, limit(limit), caller.access()));
	}

	@PostMapping("/providers")
	@ResponseStatus(HttpStatus.CREATED)
	AdminProviderResponse createAdminProvider(@Valid @RequestBody AdminProviderInput body,
			HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		NewProvider input = new NewProvider(body.applicationChannel().channel(), body.fullName(), body.firstName(),
				body.phoneNumber(), Objects.requireNonNullElse(body.languages(), List.of()), body.yearsOfExperience(),
				body.appliedCategoryCodes(), Objects.requireNonNullElse(body.preferredZoneIds(), List.of()),
				(body.homeLocation() == null) ? null : body.homeLocation().point(), body.note());
		return noStore(response, AdminProviderResponse.from(this.providers.create(input, caller.actor(), caller.access())));
	}

	@PostMapping("/providers/search")
	AdminProviderPageResponse searchAdminProviders(@Valid @RequestBody AdminProviderSearch body) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		if (body.phoneNumber() == null && body.name() == null) {
			throw new InvalidProviderRequestException("phoneNumber or name is required");
		}
		if (body.status() != null && body.status().isEmpty()) {
			throw new InvalidProviderRequestException("status needs at least one item");
		}
		return AdminProviderPageResponse.from(this.providers.search(body.phoneNumber(), body.name(), body.status(),
				body.cursor(), limit(body.limit()), caller.access(), caller.actor()));
	}

	@GetMapping("/providers/{providerId}")
	AdminProviderResponse getAdminProvider(@PathVariable UUID providerId, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return noStore(response,
				AdminProviderResponse.from(this.providers.get(providerId, caller.access(), caller.actor())));
	}

	@PatchMapping("/providers/{providerId}")
	AdminProviderResponse updateAdminProvider(@PathVariable UUID providerId,
			@Valid @RequestBody AdminProviderChanges body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		if (body.appliedCategoryCodes() != null && body.appliedCategoryCodes().isEmpty()) {
			throw new InvalidProviderRequestException("appliedCategoryCodes needs at least one item");
		}
		Optional<Integer> years = body.yearsOfExperience();
		if (years != null && years.isPresent() && (years.get() < 0 || years.get() > 70)) {
			throw new InvalidProviderRequestException("yearsOfExperience is 0 to 70");
		}
		Optional<GeoPointInput> home = body.homeLocation();
		if (home != null && home.isPresent() && (home.get().latitude() == null || home.get().longitude() == null)) {
			throw new InvalidProviderRequestException("homeLocation needs latitude and longitude");
		}
		ProviderChanges changes = new ProviderChanges(body.lockVersion(), body.reason(), body.fullName(),
				body.firstName(), body.phoneNumber(), body.languages(), years, body.appliedCategoryCodes(),
				body.preferredZoneIds(), body.coverageZoneIds(), (home == null) ? null : home.map(GeoPointInput::point));
		return noStore(response,
				AdminProviderResponse.from(this.providers.update(providerId, changes, caller.actor(), caller.access())));
	}

	@GetMapping("/providers/{providerId}/home-location")
	ProviderHomeLocationResponse getProviderHomeLocation(@PathVariable UUID providerId,
			HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS, StaffAccess.VIEW_HOME_LOCATION);
		return noStore(response,
				ProviderHomeLocationResponse.from(this.providers.homeLocation(providerId, caller.actor())));
	}

	@PostMapping("/providers/{providerId}/stage-outcomes")
	AdminProviderResponse recordProviderStageOutcome(@PathVariable UUID providerId,
			@Valid @RequestBody StageOutcomeInput body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		PipelineStage stage = body.stage().stage();
		boolean documentStage = stage.documentKind().isPresent();
		if (body.outcome() == StageOutcome.FAILED && (body.note() == null || body.note().isEmpty())) {
			throw new InvalidProviderRequestException("A FAILED outcome needs a note");
		}
		if (documentStage && body.outcome() == StageOutcome.PASSED && body.documentId() == null) {
			throw new InvalidProviderRequestException("Passing a document stage needs documentId");
		}
		if (!documentStage && body.documentId() != null) {
			throw new InvalidProviderRequestException("This stage takes no documentId");
		}
		return noStore(response, AdminProviderResponse.from(this.pipeline.recordStageOutcome(providerId,
				body.lockVersion(), stage, body.outcome(), body.documentId(), body.note(), caller.actor(),
				caller.access())));
	}

	@PutMapping("/providers/{providerId}/skills")
	AdminProviderResponse replaceProviderSkills(@PathVariable UUID providerId,
			@Valid @RequestBody ProviderSkillsInput body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		List<SkillEntry> skills = body.skills()
			.stream()
			.map(skill -> new SkillEntry(skill.code(), skill.certificationLevel()))
			.toList();
		return noStore(response, AdminProviderResponse.from(this.pipeline.replaceSkills(providerId, body.lockVersion(),
				skills, body.note(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/category-activations")
	AdminProviderResponse activateProviderCategories(@PathVariable UUID providerId,
			@Valid @RequestBody CategoryActivationInput body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.pipeline.activateCategories(providerId,
				body.lockVersion(), body.categoryCodes(), body.note(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/category-activations/{categoryCode}/deactivation")
	AdminProviderResponse deactivateProviderCategory(@PathVariable UUID providerId, @PathVariable String categoryCode,
			@Valid @RequestBody ProviderActionReason body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.pipeline.deactivateCategory(providerId, categoryCode,
				body.lockVersion(), body.reason(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/suspension")
	AdminProviderResponse suspendProvider(@PathVariable UUID providerId, @Valid @RequestBody ProviderActionReason body,
			HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.providers.suspend(providerId, body.lockVersion(),
				body.reason(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/reinstatement")
	AdminProviderResponse reinstateProvider(@PathVariable UUID providerId,
			@Valid @RequestBody ProviderActionReason body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.providers.reinstate(providerId, body.lockVersion(),
				body.reason(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/offboarding")
	AdminProviderResponse offboardProvider(@PathVariable UUID providerId, @Valid @RequestBody ProviderActionReason body,
			HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.providers.offboard(providerId, body.lockVersion(),
				body.reason(), caller.actor(), caller.access())));
	}

	@PostMapping("/providers/{providerId}/application-closure")
	AdminProviderResponse closeProviderApplication(@PathVariable UUID providerId,
			@Valid @RequestBody ProviderActionReason body, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PIPELINE);
		return noStore(response, AdminProviderResponse.from(this.providers.closeApplication(providerId,
				body.lockVersion(), body.reason(), caller.actor(), caller.access())));
	}

	@GetMapping("/providers/{providerId}/eligibility")
	ProviderEligibilityResponse getProviderEligibility(@PathVariable UUID providerId,
			@RequestParam String serviceCode) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return ProviderEligibilityResponse
			.from(this.eligibility.check(providerId, serviceCode, caller.access(), caller.actor()));
	}

	@GetMapping("/provider-requirements")
	ProviderRequirementsResponse getProviderRequirements() {
		this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return ProviderRequirementsResponse.from(this.eligibility.requirements());
	}

	@GetMapping("/providers/{providerId}/documents")
	AdminProviderDocumentListResponse listProviderDocuments(@PathVariable UUID providerId,
			HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return noStore(response, AdminProviderDocumentListResponse
			.from(this.documents.listForProvider(providerId, caller.access(), caller.actor())));
	}

	@PostMapping("/providers/{providerId}/documents")
	@ResponseStatus(HttpStatus.CREATED)
	AdminProviderDocumentResponse createProviderDocument(@PathVariable UUID providerId,
			@Valid @RequestBody ProviderDocumentInput body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		boolean identity = body.kind() == ProviderDocumentKind.IDENTITY_DOCUMENT;
		if (identity != (body.idTypeCode() != null)) {
			throw new InvalidProviderRequestException("idTypeCode is required for, and only for, identity documents");
		}
		NewProviderDocument input = new NewProviderDocument(body.kind(), body.idTypeCode(), body.documentNumber(),
				body.issuedOn(), body.expiresOn());
		return noStore(response, AdminProviderDocumentResponse
			.from(this.documents.create(providerId, input, caller.actor(), caller.access())));
	}

	static int limit(@Nullable Integer limit) {
		if (limit == null) {
			return DEFAULT_LIMIT;
		}
		if (limit < 1 || limit > 100) {
			throw new InvalidProviderRequestException("limit is 1 to 100");
		}
		return limit;
	}

	static <T> T noStore(HttpServletResponse response, T body) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return body;
	}

}
