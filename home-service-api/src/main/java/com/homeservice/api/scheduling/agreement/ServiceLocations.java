package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import com.homeservice.api.scheduling.agreement.InvalidServiceLocationException.Reason;
import com.homeservice.api.scheduling.persistence.ServiceLocationSnapshot;

/**
 * Takes an agreement's service-location snapshot from what booking passes, and maps it to the
 * published view (Plan P1.SL). Works in the caller's market scope, inside its transaction.
 */
@Component
class ServiceLocations {

	private final MarketService markets;

	private final CoverageService coverage;

	ServiceLocations(MarketService markets, CoverageService coverage) {
		this.markets = markets;
		this.coverage = coverage;
	}

	/**
	 * The snapshot of a new agreement's service location, taken at {@code now}. It checks what the
	 * stored data must satisfy, nothing more:
	 * <ul>
	 * <li>the address fits the current market's address schema (the form of each value; whether a
	 * sub-city ID names an active sub-city of the city is booking's check);</li>
	 * <li>it has a map pin;</li>
	 * <li>the zone is one of the market's active zones that cover the pin;</li>
	 * <li>the zone is in the address's city (the schema's first {@code CITY} field, if it has one),
	 * and that city is an active city of the market;</li>
	 * <li>{@code serviceTimeZone}, the agreement's time zone, is that city's time zone.</li>
	 * </ul>
	 * The values are kept as given, in the schema's display order.
	 * @throws InvalidServiceLocationException if one of these fails
	 */
	ServiceLocationSnapshot take(NewServiceLocation location, ZoneId serviceTimeZone, Instant now) {
		AddressSchemaView schema = this.markets.getAddressSchema();
		List<AddressViolation> violations = schema.validate(location.address());
		if (!violations.isEmpty()) {
			throw new InvalidServiceLocationException(Reason.ADDRESS_DOES_NOT_FIT_SCHEMA, violations);
		}
		GeoPoint pin = pin(schema, location.address());
		UUID zoneId = location.coverageZoneId();
		CoverageZoneView zone = this.coverage.findZonesCovering(pin)
			.stream()
			.filter(candidate -> candidate.id().equals(zoneId))
			.findFirst()
			.orElseThrow(() -> new InvalidServiceLocationException(Reason.ZONE_DOES_NOT_COVER_PIN));
		String cityValue = schema.fields()
			.stream()
			.filter(field -> field.inputType() == AddressInputType.CITY)
			.findFirst()
			.map(field -> location.address().get(field.key()))
			.orElse(null);
		// The schema check has made a present city value a UUID in canonical form.
		if (cityValue != null && !cityValue.isBlank() && !UUID.fromString(cityValue).equals(zone.cityId())) {
			throw new InvalidServiceLocationException(Reason.ZONE_NOT_IN_CITY);
		}
		CityView city = this.markets.findActiveCities()
			.stream()
			.filter(candidate -> candidate.id().equals(zone.cityId()))
			.findFirst()
			.orElseThrow(() -> new InvalidServiceLocationException(Reason.CITY_NOT_ACTIVE));
		if (!city.timeZone().equals(serviceTimeZone)) {
			throw new InvalidServiceLocationException(Reason.TIME_ZONE_NOT_CITYS);
		}
		Map<String, String> ordered = new LinkedHashMap<>();
		for (AddressFieldView field : schema.fields()) {
			String value = location.address().get(field.key());
			if (value != null) {
				ordered.put(field.key(), value);
			}
		}
		return new ServiceLocationSnapshot(pin.latitude(), pin.longitude(), zoneId, ordered, now);
	}

	/**
	 * The map pin: the value of the schema's first map-pin field ({@code LOCATION}, Design §13.2:
	 * "a map pin as the primary input"). The address has already passed the schema's checks, so a
	 * value present is of the form {@code "latitude,longitude"}.
	 */
	private static GeoPoint pin(AddressSchemaView schema, Map<String, String> address) {
		AddressFieldView field = schema.fields()
			.stream()
			.filter(candidate -> candidate.inputType() == AddressInputType.LOCATION)
			.findFirst()
			.orElseThrow(() -> new InvalidServiceLocationException(Reason.NO_MAP_PIN));
		String value = address.get(field.key());
		if (value == null || value.isBlank()) {
			throw new InvalidServiceLocationException(Reason.NO_MAP_PIN);
		}
		return GeoPoint.parse(value);
	}

	/**
	 * Whether an agreement's stored snapshot is the one {@code asked} would give: the same zone and
	 * the same address values (so the same pin). Both absent counts as the same.
	 * <p>
	 * The values are compared as exact strings, so a replay must send them exactly as the first
	 * call did: {@code "9.0,38.75"} and {@code "9.00,38.75"}, or a landmark with another space,
	 * differ and are refused as another location. Booking replays the stored request, so it sends
	 * the same strings.
	 */
	static boolean same(@Nullable ServiceLocationSnapshot stored, @Nullable NewServiceLocation asked) {
		if (stored == null || asked == null) {
			return stored == null && asked == null;
		}
		return stored.getCoverageZoneId().equals(asked.coverageZoneId()) && stored.getAddress().equals(asked.address());
	}

	static ServiceLocationView view(UUID agreementId, ZoneId timeZone, ServiceLocationSnapshot snapshot) {
		return new ServiceLocationView(agreementId, new GeoPoint(snapshot.getLatitude(), snapshot.getLongitude()),
				snapshot.getCoverageZoneId(), timeZone, snapshot.getAddress(), snapshot.getTakenAt());
	}

}
