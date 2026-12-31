package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.assignment.AssignmentAnswer;
import com.homeservice.api.assignment.AssignmentEnding;
import com.homeservice.api.assignment.AssignmentMode;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.JobDeclineReasonCode;
import com.homeservice.api.assignment.NewAssignment;
import com.homeservice.api.assignment.NewReplacement;
import com.homeservice.api.assignment.OverrideReasonCode;
import com.homeservice.api.assignment.RecordedResponse;
import com.homeservice.api.assignment.ResponseChannel;
import com.homeservice.api.assignment.StaffEndReasonCode;
import com.homeservice.api.assignment.StaffingSlotsChange;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The request bodies of the assignment and staffing operations (assignment.yaml AdminAssignmentInput,
 * AdminAssignmentOfferInput, AdminAssignmentResponseInput, AdminAssignmentEndInput,
 * AdminStaffingSlotsInput). A field a mode does not allow, or a missing one it needs, is a 400.
 */
final class AssignmentRequests {

	/** The contract's Idempotency-Key pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9-]{16,64}$");

	private AssignmentRequests() {
	}

	static String idempotencyKey(@Nullable String key) {
		if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new InvalidSearchRequestException();
		}
		return key;
	}

	/** Contract schema {@code AdminOverrideInput}. */
	record OverrideInput(@NotNull OverrideReasonCode reasonCode, @Nullable @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		NewAssignment.OverrideInput toInput() {
			if (this.reasonCode == OverrideReasonCode.OTHER && this.note == null) {
				throw new InvalidSearchRequestException();
			}
			return new NewAssignment.OverrideInput(this.reasonCode, this.note);
		}

	}

	/** Contract schema {@code StaffResponseChannel}: how a provider answered staff, never in the app. */
	enum StaffResponseChannel {

		PHONE(ResponseChannel.PHONE), SMS(ResponseChannel.SMS), IN_PERSON(ResponseChannel.IN_PERSON);

		private final ResponseChannel channel;

		StaffResponseChannel(ResponseChannel channel) {
			this.channel = channel;
		}

		ResponseChannel channel() {
			return this.channel;
		}

	}

	/** Contract schema {@code AdminRecordedAcceptance}. */
	record RecordedAcceptanceInput(@NotNull StaffResponseChannel channel, @NotNull Instant respondedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/**
	 * Refuses a field the body's schema does not have ({@code additionalProperties: false}): Jackson
	 * ignores unknown fields by default, so each body's record calls this from its any-setter.
	 */
	private static void refuseUnknown() {
		throw new InvalidSearchRequestException();
	}

	/**
	 * Contract schema {@code AdminAssignmentInput}: one record per {@code mode}. Each record's any-setter
	 * refuses a field it does not have, so a body with a field its mode does not allow is a 400.
	 */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "mode",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = IdentifyModeInput.class, name = "IDENTIFY_CANDIDATE"),
			@JsonSubTypes.Type(value = OfferModeInput.class, name = "OFFER"),
			@JsonSubTypes.Type(value = RecordModeInput.class, name = "RECORD_ACCEPTANCE") })
	sealed interface AssignmentInput permits IdentifyModeInput, OfferModeInput, RecordModeInput {

		@Nullable OverrideInput override();

		NewAssignment toNew(UUID occurrenceId);

	}

	/** Contract schema {@code AdminAssignmentIdentifyMode}. */
	record IdentifyModeInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID slotId, @NotNull UUID providerId,
			@NotNull String mode, @Nullable @Valid OverrideInput override,
			@Nullable @Size(min = 1, max = 500) String note) implements AssignmentInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewAssignment toNew(UUID occurrenceId) {
			return assignment(occurrenceId, this.lockVersion, this.slotId, this.providerId,
					AssignmentMode.IDENTIFY_CANDIDATE, this.override, this.note, false, null);
		}

	}

	/** Contract schema {@code AdminAssignmentOfferMode}. */
	record OfferModeInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID slotId, @NotNull UUID providerId,
			@NotNull String mode, @Nullable @Valid OverrideInput override,
			@Nullable @Size(min = 1, max = 500) String note, @Nullable Boolean alsoSms) implements AssignmentInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewAssignment toNew(UUID occurrenceId) {
			return assignment(occurrenceId, this.lockVersion, this.slotId, this.providerId, AssignmentMode.OFFER,
					this.override, this.note, Boolean.TRUE.equals(this.alsoSms), null);
		}

	}

	/** Contract schema {@code AdminAssignmentRecordMode}. */
	record RecordModeInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID slotId, @NotNull UUID providerId,
			@NotNull String mode, @Nullable @Valid OverrideInput override,
			@Nullable @Size(min = 1, max = 500) String note, @NotNull @Valid RecordedAcceptanceInput response)
			implements AssignmentInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewAssignment toNew(UUID occurrenceId) {
			return assignment(occurrenceId, this.lockVersion, this.slotId, this.providerId,
					AssignmentMode.RECORD_ACCEPTANCE, this.override, this.note, false,
					new NewAssignment.RecordedAcceptance(this.response.channel().channel(), this.response.respondedAt()));
		}

	}

	/**
	 * Contract schema {@code AdminReplacementInput}: as {@link AssignmentInput}, for the replaced
	 * assignment's slot (so no {@code slotId}); {@code lockVersion} is the replaced assignment's.
	 */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "mode",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = ReplacementIdentifyInput.class, name = "IDENTIFY_CANDIDATE"),
			@JsonSubTypes.Type(value = ReplacementOfferInput.class, name = "OFFER"),
			@JsonSubTypes.Type(value = ReplacementRecordInput.class, name = "RECORD_ACCEPTANCE") })
	sealed interface ReplacementInput permits ReplacementIdentifyInput, ReplacementOfferInput, ReplacementRecordInput {

		@Nullable OverrideInput override();

		NewReplacement toReplacement();

	}

	/** Contract schema {@code AdminReplacementIdentifyMode}. */
	record ReplacementIdentifyInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID providerId, @NotNull String mode,
			@Nullable @Valid OverrideInput override, @Nullable @Size(min = 1, max = 500) String note)
			implements ReplacementInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewReplacement toReplacement() {
			return replacement(this.lockVersion, this.providerId, AssignmentMode.IDENTIFY_CANDIDATE, this.override,
					this.note, false, null);
		}

	}

	/** Contract schema {@code AdminReplacementOfferMode}. */
	record ReplacementOfferInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID providerId, @NotNull String mode,
			@Nullable @Valid OverrideInput override, @Nullable @Size(min = 1, max = 500) String note,
			@Nullable Boolean alsoSms) implements ReplacementInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewReplacement toReplacement() {
			return replacement(this.lockVersion, this.providerId, AssignmentMode.OFFER, this.override, this.note,
					Boolean.TRUE.equals(this.alsoSms), null);
		}

	}

	/** Contract schema {@code AdminReplacementRecordMode}. */
	record ReplacementRecordInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID providerId, @NotNull String mode,
			@Nullable @Valid OverrideInput override, @Nullable @Size(min = 1, max = 500) String note,
			@NotNull @Valid RecordedAcceptanceInput response) implements ReplacementInput {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public NewReplacement toReplacement() {
			return replacement(this.lockVersion, this.providerId, AssignmentMode.RECORD_ACCEPTANCE, this.override,
					this.note, false,
					new NewAssignment.RecordedAcceptance(this.response.channel().channel(), this.response.respondedAt()));
		}

	}

	private static NewReplacement replacement(long lockVersion, UUID providerId, AssignmentMode mode,
			@Nullable OverrideInput override, @Nullable String note, boolean alsoSms,
			NewAssignment.@Nullable RecordedAcceptance response) {
		return new NewReplacement(lockVersion, providerId, mode, (override != null) ? override.toInput() : null, note,
				alsoSms, response);
	}

	private static NewAssignment assignment(UUID occurrenceId, long lockVersion, UUID slotId, UUID providerId,
			AssignmentMode mode, @Nullable OverrideInput override, @Nullable String note, boolean alsoSms,
			NewAssignment.@Nullable RecordedAcceptance response) {
		return new NewAssignment(occurrenceId, lockVersion, slotId, providerId, mode,
				(override != null) ? override.toInput() : null, note, alsoSms, response);
	}

	/** Contract schema {@code AdminAssignmentOfferInput}. */
	record OfferInput(@NotNull @Min(0) Long lockVersion, @Nullable Boolean alsoSms) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code AdminAssignmentResponseInput}. */
	record ResponseInput(@NotNull @Min(0) Long lockVersion, @NotNull RecordedResponse response,
			@NotNull StaffResponseChannel channel, @NotNull Instant respondedAt,
			@Nullable JobDeclineReasonCode declineReasonCode, @Nullable @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		AssignmentAnswer toAnswer() {
			if (this.declineReasonCode != null && this.response != RecordedResponse.DECLINED) {
				throw new InvalidSearchRequestException();
			}
			return new AssignmentAnswer(this.lockVersion, this.response, this.channel.channel(), this.respondedAt,
					this.declineReasonCode, this.note);
		}

	}

	/** Contract schema {@code AdminAssignmentEndInput}. */
	record EndInput(@NotNull @Min(0) Long lockVersion, @NotNull StaffEndReasonCode reasonCode,
			@Nullable @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		AssignmentEnding toEnding() {
			if (this.reasonCode == StaffEndReasonCode.OTHER && this.note == null) {
				throw new InvalidSearchRequestException();
			}
			return new AssignmentEnding(this.lockVersion, this.reasonCode, this.note);
		}

	}

	/** Contract schema {@code AdminStaffingSlotInput}. */
	record SlotInput(@Nullable UUID slotId, @NotNull AssignmentRole role, @Nullable String skillCode) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code AdminStaffingSlotsInput}. */
	record SlotsInput(@NotNull @Min(0) Long lockVersion, @NotNull @Size(min = 1, max = 10) List<@Valid @NotNull SlotInput> slots) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		StaffingSlotsChange toChange() {
			return new StaffingSlotsChange(this.lockVersion, this.slots.stream()
				.map(slot -> new StaffingSlotsChange.Slot(slot.slotId(), slot.role(), slot.skillCode()))
				.toList());
		}

	}

}
