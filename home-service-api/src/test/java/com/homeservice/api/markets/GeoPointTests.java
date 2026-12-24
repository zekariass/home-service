package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GeoPointTests {

	@Test
	void coordinatesInRangeAreAPoint() {
		assertThat(new GeoPoint(-90, -180)).isNotNull();
		assertThat(new GeoPoint(90, 180)).isNotNull();
		assertThat(GeoPoint.parse(" 8.995 , 38.8 ")).isEqualTo(new GeoPoint(8.995, 38.8));
		assertThat(GeoPoint.parse(new GeoPoint(8.995, 38.8).format())).isEqualTo(new GeoPoint(8.995, 38.8));
	}

	@Test
	void coordinatesOutOfRangeOrNotANumberAreRejected() {
		assertThatThrownBy(() -> new GeoPoint(90.0001, 0)).isInstanceOf(InvalidGeoPointException.class);
		assertThatThrownBy(() -> new GeoPoint(0, -180.5)).isInstanceOf(InvalidGeoPointException.class);
		assertThatThrownBy(() -> new GeoPoint(Double.NaN, 0)).isInstanceOf(InvalidGeoPointException.class);
		assertThatThrownBy(() -> new GeoPoint(0, Double.POSITIVE_INFINITY)).isInstanceOf(InvalidGeoPointException.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "8.995", "8.995,38.8,1", "north,east", "8.995;38.8" })
	void malformedTextIsRejected(String text) {
		assertThatThrownBy(() -> GeoPoint.parse(text)).isInstanceOf(InvalidGeoPointException.class);
	}

}
