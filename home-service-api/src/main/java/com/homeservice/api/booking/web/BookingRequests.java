package com.homeservice.api.booking.web;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.booking.AnswersChange;
import com.homeservice.api.booking.AnswersInput;
import com.homeservice.api.booking.InputError;
import com.homeservice.api.booking.InvalidBookingInputException;
import com.homeservice.api.booking.OfferDraft;
import com.homeservice.api.booking.ProviderArrangement;
import com.homeservice.api.booking.ProviderArrangementKind;
import com.homeservice.api.booking.RequestChanges;
import com.homeservice.api.booking.RequestDetails;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.node.ObjectNode;

/** Request bodies of the booking API (contract booking.yaml). */
final class BookingRequests {

	private BookingRequests() {
	}

	record FormAnswers(@NotNull @Min(1) Integer formVersion, @NotNull ObjectNode answers) {

		AnswersInput toInput() {
			return new AnswersInput(this.formVersion, this.answers);
		}

	}

	record FormAnswersChange(@NotNull @Min(1) Integer formVersion, @Nullable ObjectNode set,
			@Nullable List<String> remove) {

		/**
		 * The change; a question in both {@code set} and {@code remove}, or a {@code null} in
		 * {@code remove}, is a 400.
		 */
		AnswersChange toChange() {
			List<String> removed = (this.remove != null) ? this.remove : List.of();
			if (removed.stream().anyMatch(java.util.Objects::isNull)
					|| (this.set != null && removed.stream().anyMatch(this.set::has))) {
				throw new InvalidAnswersChangeException();
			}
			return new AnswersChange(this.formVersion, this.set, removed);
		}

	}

	record ServiceAddressInput(@NotNull Map<String, @Size(max = 500) String> values) {

	}

	record RequestInput(@NotNull String serviceCode, @Nullable String variantCode, @Nullable ServiceModel model,
			@Nullable @Valid FormAnswers form, @Nullable @Valid ServiceAddressInput serviceAddress,
			@Nullable @Valid ScheduleBody preferredSchedule, RecipientBodies.@Nullable @Valid Contact recipient,
			@Nullable @Size(max = 1000) String customerNotes) {

		RequestDetails toDetails() {
			return new RequestDetails(this.variantCode, this.model, (this.form != null) ? this.form.toInput() : null,
					(this.serviceAddress != null) ? this.serviceAddress.values() : null,
					(this.preferredSchedule != null) ? rule(this.preferredSchedule, "/preferredSchedule") : null,
					(this.recipient != null) ? this.recipient.toRecipient() : null, this.customerNotes);
		}

	}

	/**
	 * RequestChanges. {@code recipient} and {@code customerNotes} distinguish a missing property
	 * (unchanged, Java {@code null}) from JSON {@code null} (removed, an empty {@link Optional}).
	 */
	record RequestChangesInput(@NotNull @Min(0) Long lockVersion, @Nullable String variantCode,
			@Nullable ServiceModel model, @Nullable @Valid FormAnswersChange form,
			@Nullable @Valid ServiceAddressInput serviceAddress, @Nullable @Valid ScheduleBody preferredSchedule,
			@Nullable Optional<RecipientBodies.@Valid Contact> recipient,
			@Nullable Optional<@Size(max = 1000) String> customerNotes) {

		RequestChanges toChanges() {
			return new RequestChanges(this.lockVersion, this.variantCode, this.model,
					(this.form != null) ? this.form.toChange() : null,
					(this.serviceAddress != null) ? this.serviceAddress.values() : null,
					(this.preferredSchedule != null) ? rule(this.preferredSchedule, "/preferredSchedule") : null,
					(this.recipient != null)
							? new RequestChanges.Replacement<>(this.recipient.map(RecipientBodies.Contact::toRecipient)
								.orElse(null))
							: null,
					(this.customerNotes != null) ? new RequestChanges.Replacement<>(this.customerNotes.orElse(null))
							: null);
		}

	}

	/**
	 * AdminRequestChanges: RequestChanges with the staff reason, and a recipient that can also be a
	 * customer account (AdminRecipient).
	 */
	record AdminRequestChangesInput(@NotNull @Min(0) Long lockVersion, @Nullable @Size(min = 1, max = 500) String reason,
			@Nullable String variantCode, @Nullable ServiceModel model, @Nullable @Valid FormAnswersChange form,
			@Nullable @Valid ServiceAddressInput serviceAddress, @Nullable @Valid ScheduleBody preferredSchedule,
			@Nullable Optional<RecipientBodies.@Valid AdminView> recipient,
			@Nullable Optional<@Size(max = 1000) String> customerNotes) {

		RequestChanges toChanges() {
			return new RequestChanges(this.lockVersion, this.variantCode, this.model,
					(this.form != null) ? this.form.toChange() : null,
					(this.serviceAddress != null) ? this.serviceAddress.values() : null,
					(this.preferredSchedule != null) ? rule(this.preferredSchedule, "/preferredSchedule") : null,
					(this.recipient != null)
							? new RequestChanges.Replacement<>(this.recipient.map(RecipientBodies.AdminView::toRecipient)
								.orElse(null))
							: null,
					(this.customerNotes != null) ? new RequestChanges.Replacement<>(this.customerNotes.orElse(null))
							: null);
		}

		/** Without the details, which can be personal data. */
		@Override
		public String toString() {
			return "AdminRequestChangesInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	record LockVersionInput(@NotNull @Min(0) Long lockVersion) {

	}

	record ClarificationResponseInput(@NotNull @Min(0) Long lockVersion,
			@NotNull @Size(min = 1, max = 2000) String message) {

	}

	record WithdrawalInput(@NotNull @Min(0) Long lockVersion, @Nullable @Size(max = 500) String reason) {

	}

	record ClarificationRequestInput(@NotNull @Min(0) Long lockVersion,
			@NotNull @Size(min = 1, max = 1000) String message) {

	}

	record ReasonInput(@NotNull @Min(0) Long lockVersion, @NotNull @Size(min = 1, max = 500) String reason) {

	}

	record OfferVersionInput(@NotNull @Min(1) Integer offerVersion) {

	}

	record RejectionInput(@NotNull @Min(1) Integer offerVersion, @Nullable @Size(max = 500) String reason) {

	}

	record ProviderArrangementInput(@NotNull ProviderArrangementKind kind, @Nullable UUID providerId) {

		ProviderArrangement toArrangement() {
			return new ProviderArrangement(this.kind, this.providerId);
		}

	}

	record OfferDraftInput(@NotNull String variantCode, @NotNull AgreementKind agreementKind,
			@NotNull @Valid ScheduleBody schedule, @Nullable @Valid FormAnswersChange answerChanges,
			@Nullable Set<PriceCondition> conditions, @NotNull @Valid ProviderArrangementInput providerArrangement,
			@Nullable @Size(max = 1000) String messageToCustomer) {

		OfferDraft toDraft() {
			return draft(this.variantCode, this.agreementKind, this.schedule, this.answerChanges, this.conditions,
					this.providerArrangement, this.messageToCustomer);
		}

	}

	record OfferDraftUpdate(@NotNull @Min(0) Long lockVersion, @NotNull @Min(1) Integer offerVersion,
			@NotNull String variantCode, @NotNull AgreementKind agreementKind, @NotNull @Valid ScheduleBody schedule,
			@Nullable @Valid FormAnswersChange answerChanges, @Nullable Set<PriceCondition> conditions,
			@NotNull @Valid ProviderArrangementInput providerArrangement,
			@Nullable @Size(max = 1000) String messageToCustomer) {

		OfferDraft toDraft() {
			return draft(this.variantCode, this.agreementKind, this.schedule, this.answerChanges, this.conditions,
					this.providerArrangement, this.messageToCustomer);
		}

	}

	record ReviseOfferInput(@NotNull @Min(0) Long lockVersion, @Nullable @Min(1) Integer fromVersion) {

	}

	record AdminOfferVersionInput(@NotNull @Min(0) Long lockVersion, @NotNull @Min(1) Integer offerVersion) {

	}

	record OfferWithdrawalInput(@NotNull @Min(0) Long lockVersion, @NotNull @Min(1) Integer offerVersion,
			@NotNull @Size(min = 1, max = 500) String reason, @Nullable @Size(max = 500) String messageToCustomer) {

	}

	/** The schedule's rule; one whose parts do not fit together (an end before its start) is invalid. */
	static ScheduleRule rule(ScheduleBody body, String pointer) {
		try {
			return body.toRule();
		}
		catch (IllegalArgumentException | java.time.DateTimeException ex) {
			throw new InvalidBookingInputException("The schedule is not valid.", new InputError(pointer, "invalid"));
		}
	}

	private static OfferDraft draft(String variantCode, AgreementKind kind, ScheduleBody schedule,
			@Nullable FormAnswersChange answerChanges, @Nullable Set<PriceCondition> conditions,
			ProviderArrangementInput arrangement, @Nullable String messageToCustomer) {
		return new OfferDraft(variantCode, kind, rule(schedule, "/schedule"),
				(answerChanges != null) ? answerChanges.toChange() : null, (conditions != null) ? conditions : Set.of(),
				arrangement.toArrangement(), messageToCustomer);
	}

}
