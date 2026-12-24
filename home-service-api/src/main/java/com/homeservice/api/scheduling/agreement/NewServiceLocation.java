package com.homeservice.api.scheduling.agreement;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Where the service of a new agreement is: what the booking module passes in
 * {@link NewAgreement#serviceLocation()} from the accepted offer's request (Plan P1.A1), and what
 * the agreement keeps as its service-location snapshot (Plan P1.SL).
 * <p>
 * The map pin is not a separate field: it is the address's value for the market's map-pin field
 * (the first field of input type {@code LOCATION} in the market's address schema,
 * {@code "latitude,longitude"}), so the pin and the address can never disagree.
 * <p>
 * Personal data (Design §7.2): scheduling never logs it or puts it in an event.
 * {@link #toString} leaves out the values.
 *
 * @param address one value per field of the current market's address schema, by field key, as
 * booking's {@code ServiceAddress.values} (for Ethiopia: {@code location}, {@code city},
 * {@code sub_city}, {@code woreda}, {@code house_number}, {@code landmark}, {@code building},
 * {@code floor}, {@code apartment}; Design §13.2)
 * @param coverageZoneId the coverage zone of the current market the map pin falls in, as booking
 * resolved it ({@code ServiceAddress.zoneId})
 */
public record NewServiceLocation(Map<String, String> address, UUID coverageZoneId) {

	public NewServiceLocation {
		Objects.requireNonNull(address, "address");
		address.forEach((key, value) -> {
			Objects.requireNonNull(key, "address field key");
			Objects.requireNonNull(value, "address value");
		});
		address = Collections.unmodifiableMap(new LinkedHashMap<>(address));
		Objects.requireNonNull(coverageZoneId, "coverageZoneId");
	}

	/** Leaves out the address values, which are personal data. */
	@Override
	public String toString() {
		return "NewServiceLocation[fields=" + this.address.keySet() + ", coverageZoneId=" + this.coverageZoneId + "]";
	}

}
