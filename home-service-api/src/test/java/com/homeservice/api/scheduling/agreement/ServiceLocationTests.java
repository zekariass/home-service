package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.AddressFieldView;
import com.homeservice.api.markets.AddressInputType;
import com.homeservice.api.markets.AddressSchemaView;
import com.homeservice.api.markets.AddressViolation;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.InvalidServiceLocationException.Reason;
import com.homeservice.api.scheduling.persistence.ServiceLocationSnapshot;

/**
 * Taking the service-location snapshot (Plan P1.SL) without a database: the checks it makes, the
 * pin it derives from the address, the order it keeps, and that personal data stays out of
 * {@code toString} and exception messages. Every address here is fake.
 */
class ServiceLocationTests {

	static final UUID ZONE = UUID.fromString("01a2a7ec-0000-7000-8000-00000000a001");

	static final UUID OTHER_ZONE = UUID.fromString("01a2a7ec-0000-7000-8000-00000000a002");

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final String FAKE_LANDMARK = "Example: behind the example building, blue gate";

	static final AddressSchemaView SCHEMA = new AddressSchemaView(List.of(field("location", AddressInputType.LOCATION,
			true, null), field("woreda", AddressInputType.TEXT, true, 20), field("landmark", AddressInputType.TEXT,
					true, 200), field("floor", AddressInputType.TEXT, false, 20)));

	final MarketService markets = mock();

	final CoverageService coverage = mock();

	final ServiceLocations locations = new ServiceLocations(this.markets, this.coverage);

	static AddressFieldView field(String key, AddressInputType type, boolean required, Integer maxLength) {
		return new AddressFieldView(key, type, required, maxLength, List.of(new LocalizedName("en", key, false)));
	}

	static CoverageZoneView zone(UUID id) {
		return new CoverageZoneView(id, UUID.fromString("01a2a7ec-0000-7000-8000-00000000c001"), "Test zone", true,
				List.of());
	}

	/** A fake address, given in another order than the schema's. */
	static Map<String, String> address() {
		Map<String, String> address = new LinkedHashMap<>();
		address.put("landmark", FAKE_LANDMARK);
		address.put("woreda", "Example 00");
		address.put("location", "9.004123456789012,38.791234567890123");
		return address;
	}

	@Test
	void theSnapshotTakesThePinFromTheMapPinFieldAndKeepsTheSchemasOrder() {
		given(this.markets.getAddressSchema()).willReturn(SCHEMA);
		given(this.coverage.findZonesCovering(any())).willReturn(List.of(zone(OTHER_ZONE), zone(ZONE)));

		ServiceLocationSnapshot snapshot = this.locations.take(new NewServiceLocation(address(), ZONE), NOW);

		GeoPoint pin = GeoPoint.parse("9.004123456789012,38.791234567890123");
		assertThat(snapshot.getLatitude()).isEqualTo(pin.latitude());
		assertThat(snapshot.getLongitude()).isEqualTo(pin.longitude());
		assertThat(snapshot.getCoverageZoneId()).isEqualTo(ZONE);
		assertThat(snapshot.getTakenAt()).isEqualTo(NOW);
		assertThat(snapshot.getAddress()).containsExactly(Map.entry("location", "9.004123456789012,38.791234567890123"),
				Map.entry("woreda", "Example 00"), Map.entry("landmark", FAKE_LANDMARK));
		verify(this.coverage).findZonesCovering(pin);
	}

	@Test
	void anAddressThatDoesNotFitTheSchemaIsRefusedNamingFieldsButNoValues() {
		given(this.markets.getAddressSchema()).willReturn(SCHEMA);
		Map<String, String> address = address();
		address.put("woreda", "Example woreda name far longer than twenty");
		address.put("postcode", "00000");

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> this.locations.take(new NewServiceLocation(address, ZONE), NOW))
			.satisfies(refused -> {
				assertThat(refused.reason()).isEqualTo(Reason.ADDRESS_DOES_NOT_FIT_SCHEMA);
				assertThat(refused.violations()).containsExactly(
						new AddressViolation("woreda", AddressViolation.Problem.TOO_LONG),
						new AddressViolation("postcode", AddressViolation.Problem.UNKNOWN_FIELD));
				assertThat(refused.getMessage()).contains("woreda", "postcode")
					.doesNotContain("Example", "00000", "9.004");
			});
		verify(this.coverage, never()).findZonesCovering(any());
	}

	@Test
	void anAddressWithoutAMapPinIsRefused() {
		AddressSchemaView withoutPin = new AddressSchemaView(
				List.of(field("landmark", AddressInputType.TEXT, true, 200)));
		given(this.markets.getAddressSchema()).willReturn(withoutPin);

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> this.locations.take(new NewServiceLocation(Map.of("landmark", FAKE_LANDMARK), ZONE), NOW))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.NO_MAP_PIN);
	}

	@Test
	void anOptionalMapPinLeftOutIsRefused() {
		AddressSchemaView optionalPin = new AddressSchemaView(List.of(field("location", AddressInputType.LOCATION,
				false, null), field("landmark", AddressInputType.TEXT, true, 200)));
		given(this.markets.getAddressSchema()).willReturn(optionalPin);

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> this.locations.take(new NewServiceLocation(Map.of("landmark", FAKE_LANDMARK), ZONE), NOW))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.NO_MAP_PIN);
	}

	@Test
	void aZoneThatDoesNotCoverThePinIsRefused() {
		given(this.markets.getAddressSchema()).willReturn(SCHEMA);
		given(this.coverage.findZonesCovering(any())).willReturn(List.of(zone(OTHER_ZONE)));

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> this.locations.take(new NewServiceLocation(address(), ZONE), NOW))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.ZONE_DOES_NOT_COVER_PIN);
	}

	@Test
	void theSameLocationIsTheSameZoneAndAddressWhateverTheOrderAndTime() {
		ServiceLocationSnapshot stored = new ServiceLocationSnapshot(9.0, 38.75, ZONE,
				Map.of("location", "9.0,38.75", "landmark", FAKE_LANDMARK), NOW);
		Map<String, String> sameValues = new LinkedHashMap<>();
		sameValues.put("landmark", FAKE_LANDMARK);
		sameValues.put("location", "9.0,38.75");

		assertThat(ServiceLocations.same(stored, new NewServiceLocation(sameValues, ZONE))).isTrue();
		assertThat(ServiceLocations.same(stored, new NewServiceLocation(sameValues, OTHER_ZONE))).isFalse();
		assertThat(ServiceLocations.same(stored,
				new NewServiceLocation(Map.of("location", "9.0,38.75", "landmark", "Example: red gate"), ZONE)))
			.isFalse();
		assertThat(ServiceLocations.same(stored, null)).isFalse();
		assertThat(ServiceLocations.same(null, new NewServiceLocation(sameValues, ZONE))).isFalse();
		assertThat(ServiceLocations.same(null, null)).isTrue();
	}

	@Test
	void thePersonalDataStaysOutOfToString() {
		UUID agreementId = UUID.fromString("01a2a7ec-0000-7000-8000-00000000b001");
		ServiceLocationSnapshot snapshot = new ServiceLocationSnapshot(9.004123, 38.791234, ZONE,
				Map.of("location", "9.004123,38.791234", "landmark", FAKE_LANDMARK), NOW);
		ServiceLocationView view = ServiceLocations.view(agreementId, ZoneId.of("Africa/Addis_Ababa"), snapshot);

		assertThat(view.pin()).isEqualTo(new GeoPoint(9.004123, 38.791234));
		for (Object holder : List.of(view, snapshot, new NewServiceLocation(snapshot.getAddress(), ZONE))) {
			assertThat(holder.toString()).as(holder.getClass().getSimpleName())
				.contains("landmark", ZONE.toString())
				.doesNotContain("9.004", "38.79", "Example");
		}
	}

	@Test
	void theViewsAddressCannotBeChanged() {
		Map<String, String> address = address();
		ServiceLocationView view = new ServiceLocationView(UUID.randomUUID(), new GeoPoint(9.0, 38.75), ZONE,
				ZoneId.of("Africa/Addis_Ababa"), address, NOW);
		address.put("floor", "3");

		assertThat(view.address()).doesNotContainKey("floor");
		assertThatExceptionOfType(UnsupportedOperationException.class)
			.isThrownBy(() -> view.address().put("floor", "3"));
	}

}
