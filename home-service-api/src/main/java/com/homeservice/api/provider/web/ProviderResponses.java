package com.homeservice.api.provider.web;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.provider.ApplicationChannel;
import com.homeservice.api.provider.CategoryActivationView;
import com.homeservice.api.provider.CheckView;
import com.homeservice.api.provider.DocumentFileStatus;
import com.homeservice.api.provider.DocumentFileView;
import com.homeservice.api.provider.EligibilityReason;
import com.homeservice.api.provider.EligibilityReasonCode;
import com.homeservice.api.provider.FileUploadView;
import com.homeservice.api.provider.HomeLocationView;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentList;
import com.homeservice.api.provider.ProviderDocumentStatus;
import com.homeservice.api.provider.ProviderDocumentView;
import com.homeservice.api.provider.ProviderEligibilityView;
import com.homeservice.api.provider.ProviderPage;
import com.homeservice.api.provider.ProviderRequirementsView;
import com.homeservice.api.provider.ProviderSkillView;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderSummaryView;
import com.homeservice.api.provider.ProviderView;
import com.homeservice.api.provider.StageOutcome;
import com.homeservice.api.provider.StageRecordView;
import com.homeservice.api.provider.WithheldSection;

/**
 * The response bodies of provider.yaml, mapped by hand from the module's views. Optional
 * properties are left out rather than sent as null.
 */
final class ProviderResponses {

	private ProviderResponses() {
	}

	private static <T> @Nullable List<T> absentIfEmpty(List<T> values) {
		return values.isEmpty() ? null : values;
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderActorResponse(ProviderActor.Type type, @Nullable UUID staffId) {

		static ProviderActorResponse from(ProviderActor actor) {
			return new ProviderActorResponse(actor.type(), actor.staffId());
		}

		static @Nullable ProviderActorResponse fromNullable(@Nullable ProviderActor actor) {
			return (actor == null) ? null : from(actor);
		}

	}

	record ProviderPhotoResponse(UUID fileId, URI url, Instant urlExpiresAt) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderSkillResponse(String code, String categoryCode, @Nullable String certificationLevel,
			ProviderActorResponse recordedBy, Instant recordedAt) {

		static ProviderSkillResponse from(ProviderSkillView skill) {
			return new ProviderSkillResponse(skill.code(), skill.categoryCode(), skill.certificationLevel(),
					ProviderActorResponse.from(skill.recordedBy()), skill.recordedAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CategoryActivationResponse(String categoryCode, boolean active, ProviderActorResponse activatedBy,
			Instant activatedAt, @Nullable ProviderActorResponse deactivatedBy, @Nullable Instant deactivatedAt,
			@Nullable String deactivationReason) {

		static CategoryActivationResponse from(CategoryActivationView activation) {
			return new CategoryActivationResponse(activation.categoryCode(), activation.active(),
					ProviderActorResponse.from(activation.activatedBy()), activation.activatedAt(),
					ProviderActorResponse.fromNullable(activation.deactivatedBy()), activation.deactivatedAt(),
					activation.deactivationReason());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminStageRecordResponse(PipelineStage stage, StageOutcome outcome, ProviderActorResponse recordedBy,
			Instant recordedAt, @Nullable UUID documentId, @Nullable LocalDate validUntil, @Nullable String note) {

		static AdminStageRecordResponse from(StageRecordView record) {
			return new AdminStageRecordResponse(record.stage(), record.outcome(),
					ProviderActorResponse.from(record.recordedBy()), record.recordedAt(), record.documentId(),
					record.validUntil(), record.note());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPipelineResponse(@Nullable PipelineStage currentStage, List<AdminStageRecordResponse> stages) {
	}

	enum CheckState {

		SATISFIED, NOT_SATISFIED

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderCheckStatusResponse(PipelineStage stage, CheckState state, @Nullable LocalDate validUntil) {

		static ProviderCheckStatusResponse from(CheckView check) {
			return new ProviderCheckStatusResponse(check.stage(),
					check.satisfied() ? CheckState.SATISFIED : CheckState.NOT_SATISFIED, check.validUntil());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderResponse(UUID id, String reference, ProviderStatus status, @Nullable String statusReason,
			Instant statusChangedAt, ApplicationChannel applicationChannel, @Nullable UUID accountId,
			@Nullable Instant accountLinkCodeExpiresAt, String fullName, String firstName, String phoneNumber,
			List<String> languages, @Nullable Integer yearsOfExperience, @Nullable ProviderPhotoResponse photo,
			List<String> appliedCategoryCodes, List<UUID> preferredZoneIds, List<UUID> coverageZoneIds,
			boolean hasHomeLocation, @Nullable UUID homeZoneId, List<ProviderSkillResponse> skills,
			List<CategoryActivationResponse> categoryActivations, AdminPipelineResponse pipeline,
			List<ProviderCheckStatusResponse> checks, @Nullable List<WithheldSection> withheld, Instant createdAt,
			@Nullable ProviderActorResponse createdBy, Instant updatedAt, long lockVersion) {

		static AdminProviderResponse from(ProviderView provider) {
			return new AdminProviderResponse(provider.id(), provider.reference(), provider.status(),
					provider.statusReason(), provider.statusChangedAt(), provider.applicationChannel(),
					provider.accountId(), null, provider.fullName(), provider.firstName(), provider.phoneNumber(),
					provider.languages(), provider.yearsOfExperience(), null, provider.appliedCategoryCodes(),
					provider.preferredZoneIds(), provider.coverageZoneIds(), provider.hasHomeLocation(),
					provider.homeZoneId(), provider.skills().stream().map(ProviderSkillResponse::from).toList(),
					provider.categoryActivations().stream().map(CategoryActivationResponse::from).toList(),
					new AdminPipelineResponse(provider.currentStage(),
							provider.stages().stream().map(AdminStageRecordResponse::from).toList()),
					provider.checks().stream().map(ProviderCheckStatusResponse::from).toList(),
					absentIfEmpty(provider.withheld()), provider.createdAt(),
					ProviderActorResponse.from(provider.createdBy()), provider.updatedAt(), provider.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminProviderResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderSummaryResponse(UUID id, String reference, ProviderStatus status,
			@Nullable PipelineStage currentStage, String fullName, String firstName,
			ApplicationChannel applicationChannel, List<String> appliedCategoryCodes, List<String> activeCategoryCodes,
			@Nullable UUID homeZoneId, Instant createdAt) {

		static AdminProviderSummaryResponse from(ProviderSummaryView provider) {
			return new AdminProviderSummaryResponse(provider.id(), provider.reference(), provider.status(),
					provider.currentStage(), provider.fullName(), provider.firstName(), provider.applicationChannel(),
					provider.appliedCategoryCodes(), provider.activeCategoryCodes(), provider.homeZoneId(),
					provider.createdAt());
		}

		@Override
		public String toString() {
			return "AdminProviderSummaryResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderPageResponse(List<AdminProviderSummaryResponse> items, @Nullable String nextCursor) {

		static AdminProviderPageResponse from(ProviderPage page) {
			return new AdminProviderPageResponse(page.items().stream().map(AdminProviderSummaryResponse::from).toList(),
					page.nextCursor());
		}

	}

	record GeoPointResponse(double latitude, double longitude) {

		@Override
		public String toString() {
			return "GeoPointResponse[...]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderHomeLocationResponse(GeoPointResponse location, @Nullable UUID zoneId, Instant updatedAt) {

		static ProviderHomeLocationResponse from(HomeLocationView home) {
			return new ProviderHomeLocationResponse(
					new GeoPointResponse(home.location().latitude(), home.location().longitude()), home.zoneId(),
					home.updatedAt());
		}

		@Override
		public String toString() {
			return "ProviderHomeLocationResponse[...]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderEligibilityReasonResponse(EligibilityReasonCode code, @Nullable PipelineStage stage,
			@Nullable String categoryCode) {

		static ProviderEligibilityReasonResponse from(EligibilityReason reason) {
			return new ProviderEligibilityReasonResponse(reason.code(), reason.stage(), reason.categoryCode());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderEligibilityResponse(UUID providerId, String serviceCode, String categoryCode, String riskTierCode,
			boolean eligible, List<ProviderEligibilityReasonResponse> reasons, @Nullable LocalDate eligibleUntil,
			Instant checkedAt, @Nullable List<WithheldSection> withheld) {

		static ProviderEligibilityResponse from(ProviderEligibilityView eligibility) {
			return new ProviderEligibilityResponse(eligibility.providerId(), eligibility.serviceCode(),
					eligibility.categoryCode(), eligibility.riskTierCode(), eligibility.eligible(),
					eligibility.reasons().stream().map(ProviderEligibilityReasonResponse::from).toList(),
					eligibility.eligibleUntil(), eligibility.checkedAt(), absentIfEmpty(eligibility.withheld()));
		}

	}

	record LocalizedNameResponse(String language, String text) {

		static List<LocalizedNameResponse> from(List<LocalizedName> names) {
			return names.stream().map(name -> new LocalizedNameResponse(name.languageCode(), name.name())).toList();
		}

	}

	record RiskTierRequirementResponse(String riskTierCode, List<ProviderRequests.RecordableStage> requiredStages,
			boolean vettingApprovalRequired, boolean illustrative) {
	}

	record CertificationLevelResponse(String code, List<LocalizedNameResponse> names) {
	}

	record SkillDefinitionResponse(String code, String categoryCode, List<LocalizedNameResponse> names,
			List<CertificationLevelResponse> certificationLevels, boolean illustrative) {
	}

	record ProviderRequirementsResponse(int documentExpiryWarningDays, boolean documentExpiryWarningDaysIllustrative,
			List<RiskTierRequirementResponse> riskTiers, List<SkillDefinitionResponse> skills) {

		static ProviderRequirementsResponse from(ProviderRequirementsView requirements) {
			return new ProviderRequirementsResponse(requirements.documentExpiryWarningDays(),
					requirements.documentExpiryWarningDaysIllustrative(),
					requirements.riskTiers()
						.stream()
						.map(tier -> new RiskTierRequirementResponse(tier.riskTierCode(),
								tier.requiredStages().stream().map(stage -> ProviderRequests.RecordableStage.valueOf(stage.name())).toList(),
								tier.vettingApprovalRequired(), tier.illustrative()))
						.toList(),
					requirements.skills()
						.stream()
						.map(skill -> new SkillDefinitionResponse(skill.code(), skill.categoryCode(),
								LocalizedNameResponse.from(skill.names()),
								skill.certificationLevels()
									.stream()
									.map(level -> new CertificationLevelResponse(level.code(),
											LocalizedNameResponse.from(level.names())))
									.toList(),
								skill.illustrative()))
						.toList());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	/** The upload types of provider.yaml UploadContentType. */
	enum UploadContentType {

		IMAGE_JPEG("image/jpeg"), IMAGE_PNG("image/png"), APPLICATION_PDF("application/pdf");

		private final String mediaType;

		UploadContentType(String mediaType) {
			this.mediaType = mediaType;
		}

		@JsonValue
		String mediaType() {
			return this.mediaType;
		}

		static @Nullable UploadContentType of(@Nullable String mediaType) {
			for (UploadContentType type : values()) {
				if (type.mediaType.equals(mediaType)) {
					return type;
				}
			}
			return null;
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record DocumentFileResponse(UUID id, DocumentFileStatus status, @Nullable UploadContentType contentType,
			@Nullable Long sizeBytes, @Nullable Instant uploadedAt) {

		static DocumentFileResponse from(DocumentFileView file) {
			return new DocumentFileResponse(file.id(), file.status(), UploadContentType.of(file.contentType()), file.sizeBytes(),
					file.uploadedAt());
		}

	}

	enum UploadMethod {

		PUT

	}

	record UploadInstructionResponse(UploadMethod method, URI url, Map<String, List<String>> headers,
			Instant expiresAt) {

		@Override
		public String toString() {
			return "UploadInstructionResponse[...]";
		}

	}

	record FileUploadResponse(DocumentFileResponse file, UploadInstructionResponse upload) {

		static FileUploadResponse from(FileUploadView upload) {
			return new FileUploadResponse(DocumentFileResponse.from(upload.file()),
					new UploadInstructionResponse(UploadMethod.PUT, upload.url(), upload.headers(), upload.expiresAt()));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderDocumentResponse(UUID id, UUID providerId, String providerReference, ProviderDocumentKind kind,
			@Nullable String idTypeCode, @Nullable String documentNumber, @Nullable LocalDate issuedOn,
			@Nullable LocalDate expiresOn, ProviderDocumentStatus status, List<DocumentFileResponse> files,
			ProviderActorResponse createdBy, Instant createdAt, @Nullable Instant submittedAt,
			@Nullable ProviderActorResponse reviewedBy, @Nullable Instant reviewedAt, @Nullable String reviewNote,
			@Nullable String messageToProvider, @Nullable Instant expiryWarningAt,
			@Nullable List<WithheldSection> withheld, long lockVersion) {

		static AdminProviderDocumentResponse from(ProviderDocumentView document) {
			return new AdminProviderDocumentResponse(document.id(), document.providerId(), document.providerReference(),
					document.kind(), document.idTypeCode(), document.documentNumber(), document.issuedOn(),
					document.expiresOn(), document.status(),
					document.files().stream().map(DocumentFileResponse::from).toList(),
					ProviderActorResponse.from(document.createdBy()), document.createdAt(), document.submittedAt(),
					ProviderActorResponse.fromNullable(document.reviewedBy()), document.reviewedAt(),
					document.reviewNote(), document.messageToProvider(), document.expiryWarningAt(),
					absentIfEmpty(document.withheld()), document.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminProviderDocumentResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderDocumentListResponse(List<AdminProviderDocumentResponse> items,
			@Nullable List<WithheldSection> withheld) {

		static AdminProviderDocumentListResponse from(ProviderDocumentList list) {
			return new AdminProviderDocumentListResponse(
					list.items().stream().map(AdminProviderDocumentResponse::from).toList(),
					absentIfEmpty(list.withheld()));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderDocumentPageResponse(List<AdminProviderDocumentResponse> items, @Nullable String nextCursor,
			@Nullable List<WithheldSection> withheld) {

		static AdminProviderDocumentPageResponse from(ProviderDocumentList list) {
			return new AdminProviderDocumentPageResponse(
					list.items().stream().map(AdminProviderDocumentResponse::from).toList(), list.nextCursor(),
					absentIfEmpty(list.withheld()));
		}

	}

}
