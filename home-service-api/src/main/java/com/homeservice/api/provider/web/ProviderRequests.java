package com.homeservice.api.provider.web;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.ApplicationChannel;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.StageOutcome;

/**
 * The request bodies of provider.yaml. The limits declared here are the contract's; the rules a
 * Bean Validation annotation cannot state are checked by the controllers (400). Personal data:
 * the records' {@code toString} never shows it.
 */
final class ProviderRequests {

	static final String PHONE_NUMBER = "^\\+[1-9][0-9]{7,14}$";

	/** provider.yaml LanguageCode. */
	static final String LANGUAGE_CODE = "^[a-z]{2,3}$";

	private ProviderRequests() {
	}

	/**
	 * A field of a PATCH body that can be removed: left out, it is null (unchanged); sent as null,
	 * an empty {@link Optional} (removed); sent with a value, that value. Jackson on its own gives
	 * an empty {@code Optional} for both of the first two.
	 */
	abstract static class Removable<T> extends ValueDeserializer<Optional<T>> {

		private final Class<T> type;

		Removable(Class<T> type) {
			this.type = type;
		}

		@Override
		public Optional<T> deserialize(JsonParser parser, DeserializationContext context) {
			return Optional.of(context.readValue(parser, this.type));
		}

		@Override
		public Object getNullValue(DeserializationContext context) {
			return Optional.empty();
		}

		@Override
		public @Nullable Object getAbsentValue(DeserializationContext context) {
			return null;
		}

	}

	static final class RemovableInteger extends Removable<Integer> {

		RemovableInteger() {
			super(Integer.class);
		}

	}

	static final class RemovableGeoPoint extends Removable<GeoPointInput> {

		RemovableGeoPoint() {
			super(GeoPointInput.class);
		}

	}

	/** How an application staff record reached us. */
	enum AssistedApplicationChannel {

		FIELD_AGENT, REFERRAL, WALK_IN;

		ApplicationChannel channel() {
			return ApplicationChannel.valueOf(name());
		}

	}

	/** The stages staff record. */
	enum RecordableStage {

		SCREENING_CALL, INTERVIEW_AND_SKILLS_ASSESSMENT, IDENTITY_AND_DOCUMENT_VERIFICATION, REFERENCE_CHECKS,
		POLICE_CLEARANCE, HEALTH_CHECK, TRAINING;

		PipelineStage stage() {
			return PipelineStage.valueOf(name());
		}

	}

	record GeoPointInput(@NotNull Double latitude, @NotNull Double longitude) {

		GeoPoint point() {
			return new GeoPoint(latitude, longitude);
		}

		@Override
		public String toString() {
			return "GeoPointInput[...]";
		}

	}

	record AdminProviderInput(@NotNull AssistedApplicationChannel applicationChannel,
			@NotNull @Size(min = 1, max = 200) String fullName, @NotNull @Size(min = 1, max = 100) String firstName,
			@NotNull @Pattern(regexp = PHONE_NUMBER) String phoneNumber,
			@Nullable List<@Pattern(regexp = LANGUAGE_CODE) String> languages,
			@Nullable @Min(0) @Max(70) Integer yearsOfExperience,
			@NotEmpty List<String> appliedCategoryCodes, @Nullable List<UUID> preferredZoneIds,
			@Nullable @Valid GeoPointInput homeLocation, @Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "AdminProviderInput[...]";
		}

	}

	record AdminProviderSearch(@Nullable @Pattern(regexp = PHONE_NUMBER) String phoneNumber,
			@Nullable @Size(min = 2, max = 100) String name, @Nullable List<ProviderStatus> status,
			@Nullable @Min(1) @Max(100) Integer limit, @Nullable @Size(max = 200) String cursor) {

		@Override
		public String toString() {
			return "AdminProviderSearch[...]";
		}

	}

	/**
	 * A field left out is null and unchanged; {@code yearsOfExperience} and {@code homeLocation}
	 * sent as null are an empty {@link Optional}: removed.
	 */
	record AdminProviderChanges(@NotNull Long lockVersion, @Nullable @Size(min = 1, max = 500) String reason,
			@Nullable @Size(min = 1, max = 200) String fullName, @Nullable @Size(min = 1, max = 100) String firstName,
			@Nullable @Pattern(regexp = PHONE_NUMBER) String phoneNumber,
			@Nullable List<@Pattern(regexp = LANGUAGE_CODE) String> languages,
			@JsonDeserialize(using = RemovableInteger.class) @Nullable Optional<Integer> yearsOfExperience,
			@Nullable List<String> appliedCategoryCodes, @Nullable List<UUID> preferredZoneIds,
			@Nullable List<UUID> coverageZoneIds,
			@JsonDeserialize(using = RemovableGeoPoint.class) @Nullable Optional<GeoPointInput> homeLocation) {

		@Override
		public String toString() {
			return "AdminProviderChanges[...]";
		}

	}

	record StageOutcomeInput(@NotNull Long lockVersion, @NotNull RecordableStage stage, @NotNull StageOutcome outcome,
			@Nullable UUID documentId, @Nullable @Size(max = 1000) String note) {

		@Override
		public String toString() {
			return "StageOutcomeInput[stage=" + stage + "]";
		}

	}

	record ProviderSkillInput(@NotNull String code, @Nullable String certificationLevel) {
	}

	record ProviderSkillsInput(@NotNull Long lockVersion, @NotNull List<@Valid ProviderSkillInput> skills,
			@Nullable @Size(max = 500) String note) {
	}

	record CategoryActivationInput(@NotNull Long lockVersion, @NotEmpty List<String> categoryCodes,
			@Nullable @Size(max = 500) String note) {
	}

	record ProviderActionReason(@NotNull Long lockVersion, @NotNull @Size(min = 1, max = 500) String reason) {

		@Override
		public String toString() {
			return "ProviderActionReason[...]";
		}

	}

	record LockVersionInput(@NotNull Long lockVersion) {
	}

	record ProviderDocumentInput(@NotNull ProviderDocumentKind kind,
			@Nullable @Pattern(regexp = "^[A-Z][A-Z0-9_]*$") String idTypeCode,
			@Nullable @Size(min = 1, max = 50) String documentNumber, @Nullable LocalDate issuedOn,
			@Nullable LocalDate expiresOn) {

		@Override
		public String toString() {
			return "ProviderDocumentInput[kind=" + kind + "]";
		}

	}

	record FileUploadRequest(@NotNull String contentType, @NotNull @Min(1) @Max(10485760) Long sizeBytes,
			@NotNull @Pattern(regexp = "^[0-9a-f]{64}$") String sha256) {
	}

	record DocumentVerificationInput(@NotNull Long lockVersion, @Nullable LocalDate issuedOn,
			@Nullable LocalDate expiresOn, @Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "DocumentVerificationInput[...]";
		}

	}

	record DocumentRejectionInput(@NotNull Long lockVersion, @NotNull @Size(min = 1, max = 500) String reason,
			@NotNull @Size(min = 1, max = 500) String messageToProvider) {

		@Override
		public String toString() {
			return "DocumentRejectionInput[...]";
		}

	}

}
