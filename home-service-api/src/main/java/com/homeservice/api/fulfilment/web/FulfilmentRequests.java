package com.homeservice.api.fulfilment.web;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.fulfilment.CheckInMethod;
import com.homeservice.api.fulfilment.GpsFallbackReason;
import com.homeservice.api.fulfilment.NoAccessDecision;
import com.homeservice.api.fulfilment.NoAccessReason;
import com.homeservice.api.fulfilment.ProviderCheckIn;
import com.homeservice.api.fulfilment.RatingAspect;
import com.homeservice.api.fulfilment.RatingModeration;
import com.homeservice.api.fulfilment.RatingModerationReason;
import com.homeservice.api.fulfilment.StaffConfirmationChannel;
import com.homeservice.api.fulfilment.StaffProgressEvent;
import com.homeservice.api.fulfilment.VisitAlertOutcome;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The request bodies of the fulfilment operations of P1.E1a (fulfilment.yaml MyVisitActionInput,
 * MyCheckInInput, MyCompletionInput, AdminCheckInInput, AdminCheckInVerificationInput,
 * AdminVisitProgressInput, AdminNoteInput, LockVersionInput, AdminAlertResolutionInput). A field a
 * schema does not have is a 400 ({@code additionalProperties: false}). The code, the QR value and
 * the GPS fix are secrets or personal data: no {@code toString} here shows them.
 */
final class FulfilmentRequests {

	private FulfilmentRequests() {
	}

	/** Refuses a field the body's schema does not have: Jackson ignores unknown fields by default. */
	private static void refuseUnknown() {
		throw new InvalidFulfilmentRequestException();
	}

	/** PresentHelperAssignmentIds: unique items (uniqueItems), absent meaning none. */
	private static Set<UUID> helpers(@Nullable List<UUID> listed) {
		if (listed == null) {
			return Set.of();
		}
		Set<UUID> helpers = new HashSet<>(listed);
		if (helpers.size() != listed.size()) {
			throw new InvalidFulfilmentRequestException();
		}
		return helpers;
	}

	/** Contract schema {@code MyVisitActionInput}. */
	record ActionInput(@Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code MyCompletionInput}. */
	record CompletionInput(@Nullable @Size(max = 20) List<UUID> photoIds,
			@Nullable @Size(max = 500) String noteForCustomer, @Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		List<UUID> photos() {
			List<UUID> photos = (this.photoIds != null) ? this.photoIds : List.of();
			if (new HashSet<>(photos).size() != photos.size()) {
				throw new InvalidFulfilmentRequestException();
			}
			return photos;
		}

	}

	/** Contract schema {@code MyCheckInInput}: one record per {@code method}. */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "method",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = CodeCheckInInput.class, name = "CODE"),
			@JsonSubTypes.Type(value = QrCheckInInput.class, name = "QR"),
			@JsonSubTypes.Type(value = GpsCheckInInput.class, name = "GPS") })
	sealed interface CheckInInput permits CodeCheckInInput, QrCheckInInput, GpsCheckInInput {

		ProviderCheckIn toCheckIn();

	}

	/** Contract schema {@code MyCodeCheckInInput}. */
	record CodeCheckInInput(@NotNull String method, @NotNull @Pattern(regexp = "^[0-9]{4}$") String code,
			@Nullable @Size(max = 20) List<UUID> presentHelperAssignmentIds, @Nullable Instant recordedAt)
			implements CheckInInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public ProviderCheckIn toCheckIn() {
			return new ProviderCheckIn(CheckInMethod.CODE, this.code, null, null,
					helpers(this.presentHelperAssignmentIds), this.recordedAt);
		}

		@Override
		public String toString() {
			return "CodeCheckInInput[<hidden>]";
		}

	}

	/** Contract schema {@code MyQrCheckInInput}. */
	record QrCheckInInput(@NotNull String method, @NotNull @Pattern(regexp = "^[A-Za-z0-9_-]{22,64}$") String qrValue,
			@Nullable @Size(max = 20) List<UUID> presentHelperAssignmentIds, @Nullable Instant recordedAt)
			implements CheckInInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public ProviderCheckIn toCheckIn() {
			return new ProviderCheckIn(CheckInMethod.QR, this.qrValue, null, null,
					helpers(this.presentHelperAssignmentIds), this.recordedAt);
		}

		@Override
		public String toString() {
			return "QrCheckInInput[<hidden>]";
		}

	}

	/** Contract schema {@code MyGpsCheckInInput}. */
	record GpsCheckInInput(@NotNull String method, @NotNull @Valid GpsFixInput location,
			@NotNull GpsFallbackReason reason, @Nullable @Size(max = 20) List<UUID> presentHelperAssignmentIds,
			@Nullable Instant recordedAt) implements CheckInInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public ProviderCheckIn toCheckIn() {
			return new ProviderCheckIn(CheckInMethod.GPS, null, this.location.toFix(), this.reason,
					helpers(this.presentHelperAssignmentIds), this.recordedAt);
		}

		@Override
		public String toString() {
			return "GpsCheckInInput[<hidden>]";
		}

	}

	/**
	 * Contract schema {@code GpsFixInput}. Its ranges are checked by hand: Bean Validation's decimal
	 * limits would not state them as the contract does.
	 */
	record GpsFixInput(@NotNull Double latitude, @NotNull Double longitude, @NotNull Double accuracyMeters,
			@NotNull Instant fixedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		ProviderCheckIn.GpsFix toFix() {
			if (!within(this.latitude, -90, 90) || !within(this.longitude, -180, 180)
					|| !within(this.accuracyMeters, 0, 10_000)) {
				throw new InvalidFulfilmentRequestException();
			}
			return new ProviderCheckIn.GpsFix(this.latitude, this.longitude, this.accuracyMeters, this.fixedAt);
		}

		private static boolean within(double value, double min, double max) {
			return !Double.isNaN(value) && value >= min && value <= max;
		}

		@Override
		public String toString() {
			return "GpsFixInput[<hidden>]";
		}

	}

	/** Contract schema {@code AdminCheckInInput}. */
	record AdminCheckInInput(@NotNull @Min(0) Long lockVersion, @NotNull Instant arrivedAt,
			@NotNull StaffConfirmationChannel confirmedThrough,
			@Nullable @Size(max = 20) List<UUID> presentHelperAssignmentIds,
			@NotNull @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		Set<UUID> helpers() {
			return FulfilmentRequests.helpers(this.presentHelperAssignmentIds);
		}

	}

	/** Contract schema {@code AdminCheckInVerificationInput}'s {@code decision}. */
	enum VerificationDecision {

		VERIFY, REJECT

	}

	/** Contract schema {@code AdminCheckInVerificationInput}. */
	record AdminCheckInVerificationInput(@NotNull @Min(0) Long lockVersion, @NotNull VerificationDecision decision,
			@NotNull @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code AdminVisitProgressInput}. */
	record AdminVisitProgressInput(@NotNull @Min(0) Long lockVersion, @NotNull StaffProgressEvent event,
			@NotNull Instant occurredAt, @NotNull @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code MyNoAccessReportInput}. The fix and the note are never shown. */
	record NoAccessReportInput(@NotNull NoAccessReason reason, @Nullable @Valid GpsFixInput location,
			@Nullable @Size(max = 500) String note, @Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		ProviderCheckIn.@Nullable GpsFix fix() {
			return (this.location != null) ? this.location.toFix() : null;
		}

		@Override
		public String toString() {
			return "NoAccessReportInput[reason=" + this.reason + ", <hidden>]";
		}

	}

	/** Contract schema {@code AdminNoAccessDecisionInput}. The note is never shown. */
	record AdminNoAccessDecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull NoAccessDecision decision,
			@NotNull @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public String toString() {
			return "AdminNoAccessDecisionInput[decision=" + this.decision + ", <hidden>]";
		}

	}

	/** Contract schema {@code CustomerRatingInput}. The feedback is never shown. */
	record CustomerRatingInput(@NotNull @Min(1) @Max(5) Integer overall,
			@Nullable @Size(max = 10) List<@NotNull @Valid AspectScoreInput> aspects,
			@Nullable @Size(max = 1000) String feedback) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		/** The aspect scores; identical items are a 400 (uniqueItems), a repeated code a 422. */
		List<RatingAspect> scores() {
			List<AspectScoreInput> listed = (this.aspects != null) ? this.aspects : List.of();
			if (new HashSet<>(listed).size() != listed.size()) {
				throw new InvalidFulfilmentRequestException();
			}
			return listed.stream().map(aspect -> new RatingAspect(aspect.code(), aspect.score())).toList();
		}

		@Override
		public String toString() {
			return "CustomerRatingInput[<hidden>]";
		}

	}

	/** Contract schema {@code RatingAspectScore}. */
	record AspectScoreInput(@NotNull @Pattern(regexp = "^[a-z][a-z0-9_-]{0,39}$") String code,
			@NotNull @Min(1) @Max(5) Integer score) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code AdminRatingModerationInput}. The note is never shown. */
	record AdminRatingModerationInput(@NotNull @Min(0) Long lockVersion, @NotNull RatingModeration action,
			@NotNull RatingModerationReason reason, @Nullable @Size(max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public String toString() {
			return "AdminRatingModerationInput[action=" + this.action + ", reason=" + this.reason + ", <hidden>]";
		}

	}

	/** Contract schema {@code CompletionPhotoConsentInput}. */
	record PhotoConsentInput(@NotNull Boolean granted) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code AdminNoteInput}. */
	record AdminNoteInput(@NotNull @Min(0) Long lockVersion, @NotNull @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** booking.yaml {@code LockVersionInput}. */
	record LockVersionInput(@NotNull @Min(0) Long lockVersion) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code StaffOutcome}: the outcomes staff choose themselves. */
	enum StaffOutcome {

		REPLACEMENT_ARRANGED(VisitAlertOutcome.REPLACEMENT_ARRANGED),
		PROVIDER_ON_THE_WAY(VisitAlertOutcome.PROVIDER_ON_THE_WAY),
		CUSTOMER_CONTACTED(VisitAlertOutcome.CUSTOMER_CONTACTED), FINANCE_REVIEWED(VisitAlertOutcome.FINANCE_REVIEWED),
		OTHER(VisitAlertOutcome.OTHER);

		private final VisitAlertOutcome outcome;

		StaffOutcome(VisitAlertOutcome outcome) {
			this.outcome = outcome;
		}

		VisitAlertOutcome outcome() {
			return this.outcome;
		}

	}

	/** Contract schema {@code AdminAlertResolutionInput}. */
	record AdminAlertResolutionInput(@NotNull @Min(0) Long lockVersion, @NotNull StaffOutcome outcome,
			@Nullable @Size(max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

}
