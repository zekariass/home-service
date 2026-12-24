package com.homeservice.api.markets;

import java.util.Locale;

/**
 * A point on the earth in WGS 84 (SRID 4326) decimal degrees, the reference system of every
 * PostGIS column (Design §15.4). Coordinates are not money, so {@code double} is fine.
 *
 * @param latitude -90 to 90
 * @param longitude -180 to 180
 */
public record GeoPoint(double latitude, double longitude) {

	/** @throws InvalidGeoPointException if a coordinate is out of range or not a number */
	public GeoPoint {
		if (!(latitude >= -90 && latitude <= 90) || !(longitude >= -180 && longitude <= 180)) {
			throw new InvalidGeoPointException();
		}
	}

	/**
	 * Parses {@code "latitude,longitude"}, for example {@code "9.005,38.79"}.
	 * @throws InvalidGeoPointException if the text is not two coordinates in range
	 */
	public static GeoPoint parse(String text) {
		String[] parts = text.split(",", -1);
		if (parts.length != 2) {
			throw new InvalidGeoPointException();
		}
		try {
			return new GeoPoint(Double.parseDouble(parts[0].strip()), Double.parseDouble(parts[1].strip()));
		}
		catch (NumberFormatException ex) {
			throw new InvalidGeoPointException();
		}
	}

	/** {@code "latitude,longitude"}, the form {@link #parse} reads. */
	public String format() {
		return String.format(Locale.ROOT, "%s,%s", latitude, longitude);
	}

}
