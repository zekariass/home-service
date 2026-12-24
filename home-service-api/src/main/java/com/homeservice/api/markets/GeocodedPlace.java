package com.homeservice.api.markets;

/**
 * A place a geocoder knows.
 *
 * @param label a display description, for example a street or landmark name
 * @param point where it is
 */
public record GeocodedPlace(String label, GeoPoint point) {

}
