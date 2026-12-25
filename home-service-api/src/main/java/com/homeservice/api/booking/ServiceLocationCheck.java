package com.homeservice.api.booking;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.markets.AddressFieldView;
import com.homeservice.api.markets.AddressInputType;
import com.homeservice.api.markets.AddressSchemaView;
import com.homeservice.api.markets.AddressViolation;
import com.homeservice.api.markets.CityView;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.SubCityView;

/**
 * Checks a request's service address against the current market's configuration and resolves the
 * coverage zone its map pin falls in (Design §13.1, §13.2): what scheduling's service-location
 * snapshot needs, and booking's own checks besides (Plan P1.SL follow-ups for P1.A1).
 * <ul>
 * <li>The address fits the market's address schema (required fields, no unknown field, lengths,
 * the pin's form, IDs for city and sub-city).</li>
 * <li>The city is an active city of the market, and the sub-city an active sub-city of that city
 * (scheduling checks only the form of these IDs).</li>
 * <li>The pin falls in an active coverage zone where the service is available, and that zone is in
 * the address's city.</li>
 * </ul>
 * The errors name fields only, never a value (personal data). Works in the caller's market scope.
 */
@Component
class ServiceLocationCheck {

	private final MarketService markets;

	private final CoverageService coverage;

	ServiceLocationCheck(MarketService markets, CoverageService coverage) {
		this.markets = markets;
		this.coverage = coverage;
	}

	/**
	 * The result of a check.
	 * @param zoneId the coverage zone the pin falls in, when the address is acceptable
	 * @param timeZone the IANA time zone of the zone's city, when the address is acceptable
	 * @param errors every problem, each at {@code <prefix>/values/<field>}; empty when acceptable
	 */
	record Result(@Nullable UUID zoneId, @Nullable ZoneId timeZone, List<InputError> errors) {

		Result {
			errors = List.copyOf(errors);
		}

		boolean acceptable() {
			return this.errors.isEmpty();
		}

	}

	/**
	 * Checks the address for a service.
	 * @param address the address values by field key
	 * @param serviceZoneIds the active coverage zones the service is available in
	 * @param pointer the JSON pointer of the address in the request body, for example
	 * {@code /serviceAddress}
	 */
	Result check(Map<String, String> address, List<UUID> serviceZoneIds, String pointer) {
		AddressSchemaView schema = this.markets.getAddressSchema();
		List<InputError> errors = new ArrayList<>();
		for (AddressViolation violation : schema.validate(address)) {
			errors.add(new InputError(pointer + "/values/" + violation.fieldKey(), code(violation.problem())));
		}
		if (!errors.isEmpty()) {
			return new Result(null, null, errors);
		}
		Optional<AddressFieldView> pinField = first(schema, AddressInputType.LOCATION);
		if (pinField.isEmpty() || blank(address.get(pinField.get().key()))) {
			return new Result(null, null, List.of(new InputError(
					pointer + "/values/" + pinField.map(AddressFieldView::key).orElse("location"), "required")));
		}
		Optional<AddressFieldView> cityField = first(schema, AddressInputType.CITY);
		Optional<AddressFieldView> subCityField = first(schema, AddressInputType.SUB_CITY);
		UUID cityId = cityField.map(field -> address.get(field.key())).filter(value -> !blank(value))
			.map(UUID::fromString).orElse(null);
		List<CityView> activeCities = this.markets.findActiveCities();
		if (cityId != null && activeCities.stream().noneMatch(city -> city.id().equals(cityId))) {
			errors.add(new InputError(pointer + "/values/" + cityField.get().key(), "unknown"));
			return new Result(null, null, errors);
		}
		if (subCityField.isPresent() && !blank(address.get(subCityField.get().key()))) {
			UUID subCityId = UUID.fromString(address.get(subCityField.get().key()));
			boolean known = cityId != null && this.markets.findActiveSubCities(cityId).stream()
				.map(SubCityView::id).anyMatch(subCityId::equals);
			if (!known) {
				errors.add(new InputError(pointer + "/values/" + subCityField.get().key(), "unknown"));
				return new Result(null, null, errors);
			}
		}
		GeoPoint pin = GeoPoint.parse(address.get(pinField.get().key()));
		Optional<CoverageZoneView> zone = this.coverage.findZonesCovering(pin).stream()
			.filter(candidate -> serviceZoneIds.contains(candidate.id()))
			.findFirst();
		if (zone.isEmpty()) {
			return new Result(null, null,
					List.of(new InputError(pointer + "/values/" + pinField.get().key(), "outside_coverage")));
		}
		if (cityId != null && !cityId.equals(zone.get().cityId())) {
			return new Result(null, null, List.of(new InputError(pointer + "/values/" + cityField.get().key(),
					"does_not_match_location")));
		}
		Optional<CityView> city = activeCities.stream().filter(candidate -> candidate.id().equals(zone.get().cityId()))
			.findFirst();
		if (city.isEmpty()) {
			return new Result(null, null,
					List.of(new InputError(pointer + "/values/" + pinField.get().key(), "outside_coverage")));
		}
		return new Result(zone.get().id(), city.get().timeZone(), List.of());
	}

	private static Optional<AddressFieldView> first(AddressSchemaView schema, AddressInputType type) {
		return schema.fields().stream().filter(field -> field.inputType() == type).findFirst();
	}

	private static boolean blank(@Nullable String value) {
		return value == null || value.isBlank();
	}

	private static String code(AddressViolation.Problem problem) {
		return switch (problem) {
			case MISSING -> "required";
			case INVALID_VALUE -> "invalid";
			default -> problem.name().toLowerCase(Locale.ROOT);
		};
	}

}
