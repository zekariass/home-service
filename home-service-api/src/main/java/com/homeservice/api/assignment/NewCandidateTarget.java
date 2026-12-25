package com.homeservice.api.assignment;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;

/**
 * What a candidate search for a booking request needs, as booking records it with
 * {@link CandidateTargets#record} (assignment.yaml, MODULE DEPENDENCIES, "A REQUEST target"). The
 * time is not part of it: staff name it in each search, for the offer they are building.
 * <p>
 * <b>Personal data</b>: the {@link #pin} locates the customer's home. {@link #toString} leaves it
 * out, but it is a {@link GeoPoint}, whose own {@code toString} prints the coordinates: never log it.
 *
 * @param requestId the booking request, an opaque ID
 * @param serviceCode the catalogue code of the requested service
 * @param variantCode the catalogue code of the variant, if chosen
 * @param riskTierCode the service's risk tier code
 * @param pin the service address's map pin; absent while the request has none
 * @param coverageZoneId the coverage zone the pin falls in; present exactly when the pin is
 * @param languageCodes the languages the household asked for, at most 5 (Design §8.1)
 * @param customerId the customer who receives the service, for continuity and household blocks
 */
public record NewCandidateTarget(UUID requestId, String serviceCode, @Nullable String variantCode, String riskTierCode,
		@Nullable GeoPoint pin, @Nullable UUID coverageZoneId, List<String> languageCodes, @Nullable UUID customerId) {

	private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}");

	public NewCandidateTarget {
		Objects.requireNonNull(requestId, "requestId");
		code(serviceCode, "serviceCode");
		if (variantCode != null) {
			code(variantCode, "variantCode");
		}
		code(riskTierCode, "riskTierCode");
		if ((pin == null) != (coverageZoneId == null)) {
			throw new IllegalArgumentException("A target has a pin and its coverage zone, or neither");
		}
		languageCodes = List.copyOf(languageCodes);
		if (languageCodes.size() > 5 || languageCodes.stream().anyMatch(code -> !LANGUAGE.matcher(code).matches())
				|| languageCodes.stream().distinct().count() != languageCodes.size()) {
			throw new IllegalArgumentException("At most 5 distinct language codes of 2 or 3 lower-case letters");
		}
	}

	private static void code(String value, String name) {
		if (value == null || value.length() > 60 || !CODE.matcher(value).matches()) {
			throw new IllegalArgumentException(name + " is a catalogue code");
		}
	}

	@Override
	public String toString() {
		return "NewCandidateTarget[requestId=" + this.requestId + ", serviceCode=" + this.serviceCode + ", variantCode="
				+ this.variantCode + ", riskTierCode=" + this.riskTierCode + ", pin=<redacted>, coverageZoneId="
				+ this.coverageZoneId + ", languageCodes=" + this.languageCodes.size() + "]";
	}

}
