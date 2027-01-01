package com.homeservice.api.markets.web;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.markets.GeneralSettings;
import com.homeservice.api.markets.GoLiveService;
import com.homeservice.api.markets.MarketSetupException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

/**
 * The request bodies of market set-up (markets.yaml). Enumerated values arrive as strings and are
 * checked by the service (422) or the controller (400); lengths are checked by the controller.
 */
final class MarketSetupRequests {

	private MarketSetupRequests() {
	}

	/** AdminMarketInput. */
	record AdminMarketInput(@NotNull String code, @NotNull @Valid GeneralSettingsInput general) {

	}

	/** GeneralSettingsContent. */
	record GeneralSettingsInput(@NotNull String section, @NotNull String name, @NotNull @Valid List<MarketTextInput> names,
			@NotNull String defaultCurrency, @NotNull @Valid CustomerRoundingInput customerRounding,
			@NotNull String currencyDisplay, @NotNull List<String> languages, @NotNull String defaultLanguage,
			@NotNull String timeZone, @NotNull @Valid CalendarDisplayInput calendarDisplay,
			@NotNull @Valid TimeOfDayInput timeOfDay) {

		/** The content; a JSON null inside one of its lists is 422 {@code invalid} at that element. */
		GeneralSettings toSettings() {
			List<MarketSetupException.InputError> nulls = new ArrayList<>();
			nullElements(this.names, "/general/names", nulls);
			nullElements(this.languages, "/general/languages", nulls);
			nullElements(this.calendarDisplay.calendars(), "/general/calendarDisplay/calendars", nulls);
			nullElements(this.timeOfDay.conventions(), "/general/timeOfDay/conventions", nulls);
			if (!nulls.isEmpty()) {
				throw MarketSetupException.invalid("The market is not acceptable.", nulls);
			}
			return new GeneralSettings(this.section, this.name,
					this.names.stream()
						.map(text -> new GeneralSettings.Text(text.language(), text.text(), text.needsReview()))
						.toList(),
					this.defaultCurrency,
					new GeneralSettings.Rounding(this.customerRounding.mode(), this.customerRounding.increment()),
					this.currencyDisplay, this.languages, this.defaultLanguage, this.timeZone,
					new GeneralSettings.CalendarDisplay(this.calendarDisplay.calendars(),
							this.calendarDisplay.gregorianAlongside()),
					new GeneralSettings.TimeOfDay(this.timeOfDay.conventions(), this.timeOfDay.clock()));
		}

	}

	private static void nullElements(List<?> values, String at, List<MarketSetupException.InputError> errors) {
		for (int i = 0; i < values.size(); i++) {
			if (values.get(i) == null) {
				errors.add(new MarketSetupException.InputError(at + "/" + i, "invalid"));
			}
		}
	}

	/** AdminMarketText. */
	record MarketTextInput(@NotNull String language, @NotNull String text, @NotNull Boolean needsReview) {

	}

	/** CustomerRounding. */
	record CustomerRoundingInput(@NotNull String mode, @NotNull String increment) {

	}

	/** MarketCalendarDisplay. */
	record CalendarDisplayInput(@NotNull List<String> calendars, @NotNull Boolean gregorianAlongside) {

	}

	/** MarketTimeOfDay. */
	record TimeOfDayInput(@NotNull List<String> conventions, @NotNull String clock) {

	}

	/** AdminMarketPackEvidenceInput. */
	record AdminMarketPackEvidenceInput(@Nullable Long lockVersion, @NotNull String outcome, @NotNull String reference,
			@Nullable String note) {

	}

	/** AdminMarketPackEvidenceWithdrawal. */
	record AdminMarketPackEvidenceWithdrawalInput(@NotNull Long lockVersion, @NotNull String reason) {

	}

	/** AdminGoLiveRequestInput. */
	record AdminGoLiveRequestInput(@Nullable String note) {

	}

	/** AdminGoLiveRequestWithdrawal. */
	record AdminGoLiveRequestWithdrawalInput(@NotNull Long lockVersion, @NotNull String reason) {

	}

	/** AdminGoLiveDecision: a union by {@code decision}. */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "decision",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = AdminGoLiveApprovalInput.class, name = "APPROVE"),
			@JsonSubTypes.Type(value = AdminGoLiveRejectionInput.class, name = "REJECT") })
	sealed interface AdminGoLiveDecisionInput permits AdminGoLiveApprovalInput, AdminGoLiveRejectionInput {

		GoLiveService.Decision toDecision();

	}

	/** AdminGoLiveApproval. */
	record AdminGoLiveApprovalInput(@NotNull Long lockVersion, @NotNull String decision,
			@NotNull String reviewedFingerprint, @Nullable String reason) implements AdminGoLiveDecisionInput {

		@Override
		public GoLiveService.Decision toDecision() {
			return new GoLiveService.Decision.Approve(this.lockVersion, this.reviewedFingerprint, this.reason);
		}

	}

	/** AdminGoLiveRejection. */
	record AdminGoLiveRejectionInput(@NotNull Long lockVersion, @NotNull String decision, @NotNull String reason)
			implements AdminGoLiveDecisionInput {

		@Override
		public GoLiveService.Decision toDecision() {
			return new GoLiveService.Decision.Reject(this.lockVersion, this.reason);
		}

	}

}
