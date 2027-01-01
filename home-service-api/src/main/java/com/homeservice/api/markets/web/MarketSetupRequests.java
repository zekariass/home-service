package com.homeservice.api.markets.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.markets.GeneralSettings;
import com.homeservice.api.markets.SettingsRoundingMode;
import com.homeservice.api.markets.SettingsText;
import com.homeservice.api.markets.GoLiveService;
import com.homeservice.api.markets.MarketGeographyService;
import com.homeservice.api.markets.MarketSetupException;
import com.homeservice.api.markets.ZoneBoundary;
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
			List<MarketSetupException.InputError> choices = new ArrayList<>();
			SettingsRoundingMode mode = choice(SettingsRoundingMode.class, this.customerRounding.mode(),
					"/general/customerRounding/mode", choices);
			GeneralSettings.CurrencyDisplay display = choice(GeneralSettings.CurrencyDisplay.class,
					this.currencyDisplay, "/general/currencyDisplay", choices);
			List<GeneralSettings.Calendar> calendars = choices(GeneralSettings.Calendar.class,
					this.calendarDisplay.calendars(), "/general/calendarDisplay/calendars", choices);
			List<GeneralSettings.TimeOfDayConvention> conventions = choices(GeneralSettings.TimeOfDayConvention.class,
					this.timeOfDay.conventions(), "/general/timeOfDay/conventions", choices);
			GeneralSettings.Clock clock = choice(GeneralSettings.Clock.class, this.timeOfDay.clock(),
					"/general/timeOfDay/clock", choices);
			if (!choices.isEmpty()) {
				throw MarketSetupException.invalid("The market is not acceptable.", choices);
			}
			return new GeneralSettings(this.section, this.name,
					this.names.stream()
						.map(text -> new SettingsText(text.language(), text.text(), text.needsReview()))
						.toList(),
					this.defaultCurrency, new GeneralSettings.CustomerRounding(mode, this.customerRounding.increment()),
					display, this.languages, this.defaultLanguage, this.timeZone,
					new GeneralSettings.CalendarDisplay(calendars, this.calendarDisplay.gregorianAlongside()),
					new GeneralSettings.TimeOfDay(conventions, clock));
		}

		/** The enum constant of that name, or null with 422 {@code invalid} at the pointer. */
		private static <E extends Enum<E>> E choice(Class<E> type, String value, String at,
				List<MarketSetupException.InputError> errors) {
			for (E constant : type.getEnumConstants()) {
				if (constant.name().equals(value)) {
					return constant;
				}
			}
			errors.add(new MarketSetupException.InputError(at, "invalid"));
			return type.getEnumConstants()[0];
		}

		private static <E extends Enum<E>> List<E> choices(Class<E> type, List<String> values, String at,
				List<MarketSetupException.InputError> errors) {
			List<E> constants = new ArrayList<>();
			for (int i = 0; i < values.size(); i++) {
				constants.add(choice(type, values.get(i), at + "/" + i, errors));
			}
			return constants;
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

	// --- cities, sub-cities and coverage zones (markets.yaml, CITIES) ---

	private static final java.util.regex.Pattern LANGUAGE = java.util.regex.Pattern
		.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*");

	/** AdminMarketTexts, within the schema's limits (400 otherwise). */
	private static List<MarketGeographyService.Text> texts(List<MarketTextInput> names) {
		List<MarketGeographyService.Text> texts = new ArrayList<>();
		for (MarketTextInput name : names) {
			if (name == null || !LANGUAGE.matcher(name.language()).matches()) {
				throw new BadMarketSetupRequestException();
			}
			texts.add(new MarketGeographyService.Text(name.language(), MarketSetupCallers.text(name.text(), 200),
					name.needsReview()));
		}
		return texts;
	}

	private static String checkedName(String name) {
		return MarketSetupCallers.text(name, 100);
	}

	private static String checkedTimeZone(String timeZone) {
		if (timeZone.length() > 64) {
			throw new BadMarketSetupRequestException();
		}
		return timeZone;
	}

	/** AdminCityInput. */
	record AdminCityInput(@NotNull String name, @NotNull @Valid List<MarketTextInput> names, @NotNull String timeZone,
			@NotNull Boolean active) {

		MarketGeographyService.CityInput toInput() {
			return new MarketGeographyService.CityInput(checkedName(this.name), texts(this.names), checkedTimeZone(this.timeZone),
					this.active);
		}

	}

	/** AdminCityUpdate. */
	record AdminCityUpdateInput(@NotNull Long lockVersion, @NotNull String name,
			@NotNull @Valid List<MarketTextInput> names, @NotNull String timeZone, @NotNull Boolean active) {

		MarketGeographyService.CityInput toInput() {
			return new AdminCityInput(this.name, this.names, this.timeZone, this.active).toInput();
		}

	}

	/** AdminSubCityInput. */
	record AdminSubCityInput(@NotNull String name, @NotNull @Valid List<MarketTextInput> names,
			@NotNull Boolean active) {

		MarketGeographyService.SubCityInput toInput() {
			return new MarketGeographyService.SubCityInput(checkedName(this.name), texts(this.names), this.active);
		}

	}

	/** AdminSubCityUpdate. */
	record AdminSubCityUpdateInput(@NotNull Long lockVersion, @NotNull String name,
			@NotNull @Valid List<MarketTextInput> names, @NotNull Boolean active) {

		MarketGeographyService.SubCityInput toInput() {
			return new AdminSubCityInput(this.name, this.names, this.active).toInput();
		}

	}

	/** AdminCoverageZoneInput. */
	record AdminCoverageZoneInput(@NotNull UUID cityId, @NotNull String name,
			@NotNull @Valid List<MarketTextInput> names, @NotNull Boolean illustrative, @NotNull Boolean active,
			@NotNull BoundaryInput boundary) {

		MarketGeographyService.ZoneInput toInput() {
			return new MarketGeographyService.ZoneInput(checkedName(this.name), texts(this.names), this.illustrative,
					this.active, this.boundary.toBoundary());
		}

	}

	/** AdminCoverageZoneUpdate. */
	record AdminCoverageZoneUpdateInput(@NotNull Long lockVersion, @NotNull String name,
			@NotNull @Valid List<MarketTextInput> names, @NotNull Boolean illustrative, @NotNull Boolean active,
			@NotNull BoundaryInput boundary) {

		MarketGeographyService.ZoneInput toInput() {
			return new MarketGeographyService.ZoneInput(checkedName(this.name), texts(this.names), this.illustrative,
					this.active, this.boundary.toBoundary());
		}

	}

	/**
	 * A zone's boundary as drawn: a GeoJSON Polygon or MultiPolygon, by {@code type}
	 * (GeoJsonPolygon, GeoJsonMultiPolygon). The shape is checked here (400); whether it is a valid
	 * geometry is the service's (422).
	 */
	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type",
			visible = true)
	@JsonSubTypes({ @JsonSubTypes.Type(value = PolygonInput.class, name = "Polygon"),
			@JsonSubTypes.Type(value = MultiPolygonInput.class, name = "MultiPolygon") })
	sealed interface BoundaryInput permits PolygonInput, MultiPolygonInput {

		ZoneBoundary toBoundary();

	}

	/** GeoJsonPolygon. */
	record PolygonInput(@NotNull String type, @NotNull List<List<List<Double>>> coordinates) implements BoundaryInput {

		@Override
		public ZoneBoundary toBoundary() {
			return ZoneBoundary.polygon(rings(this.coordinates));
		}

	}

	/** GeoJsonMultiPolygon. */
	record MultiPolygonInput(@NotNull String type, @NotNull List<List<List<List<Double>>>> coordinates)
			implements BoundaryInput {

		@Override
		public ZoneBoundary toBoundary() {
			if (this.coordinates.isEmpty()) {
				throw new BadMarketSetupRequestException();
			}
			List<List<List<List<Double>>>> polygons = new ArrayList<>();
			for (List<List<List<Double>>> polygon : this.coordinates) {
				polygons.add(rings(polygon));
			}
			return ZoneBoundary.multiPolygon(polygons);
		}

	}

	/** A polygon's rings: at least one, each a list of positions of two numbers (400 otherwise). */
	private static List<List<List<Double>>> rings(@Nullable List<List<List<Double>>> rings) {
		if (rings == null || rings.isEmpty()) {
			throw new BadMarketSetupRequestException();
		}
		for (List<List<Double>> ring : rings) {
			if (ring == null) {
				throw new BadMarketSetupRequestException();
			}
			for (List<Double> position : ring) {
				if (position == null || position.size() != 2 || position.stream().anyMatch(Objects::isNull)) {
					throw new BadMarketSetupRequestException();
				}
			}
		}
		return rings;
	}

}
