package com.homeservice.api.markets;

import java.util.ArrayList;
import java.util.List;

import com.homeservice.api.markets.MarketSetupException.InputError;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * The checks a boundary passes before PostGIS sees it (markets.yaml createAdminCoverageZone): each
 * with the JSON pointer of the request, whether drawn as a Polygon or a MultiPolygon.
 */
class ZoneBoundaryTests {

	private static final List<List<Double>> SQUARE = List.of(List.of(40.0, 10.0), List.of(40.1, 10.0),
			List.of(40.1, 10.1), List.of(40.0, 10.1), List.of(40.0, 10.0));

	@Test
	void aClosedRingWithinRangeHasNoProblem() {
		assertThat(ZoneBoundary.polygon(List.of(SQUARE)).problems("/boundary")).isEmpty();
		assertThat(ZoneBoundary.multiPolygon(List.of(List.of(SQUARE), List.of(SQUARE))).problems("/boundary")).isEmpty();
	}

	@Test
	void aRingOfFewerThanFourPositionsIsAnInvalidGeometry() {
		List<List<Double>> triangle = List.of(List.of(40.0, 10.0), List.of(40.1, 10.0), List.of(40.0, 10.0));
		assertThat(ZoneBoundary.polygon(List.of(triangle)).problems("/boundary"))
			.containsExactly(new InputError("/boundary/coordinates/0", "invalid_geometry"));
	}

	@Test
	void aRingThatIsNotClosedIsAnInvalidGeometryAtItsPointer() {
		List<List<Double>> open = List.of(List.of(40.0, 10.0), List.of(40.1, 10.0), List.of(40.1, 10.1),
				List.of(40.0, 10.1));
		assertThat(ZoneBoundary.multiPolygon(List.of(List.of(SQUARE), List.of(SQUARE, open))).problems("/boundary"))
			.containsExactly(new InputError("/boundary/coordinates/1/1", "invalid_geometry"));
	}

	@Test
	void aCoordinateOutOfRangeIsAnInvalidGeometryAtItsPosition() {
		List<List<Double>> ring = new ArrayList<>(SQUARE);
		ring.set(1, List.of(180.5, 10.0));
		ring.set(2, List.of(40.1, -90.5));
		assertThat(ZoneBoundary.polygon(List.of(ring)).problems("/boundary")).containsExactly(
				new InputError("/boundary/coordinates/0/1", "invalid_geometry"),
				new InputError("/boundary/coordinates/0/2", "invalid_geometry"));
		assertThat(ZoneBoundary.polygon(List.of(List.of(List.of(180.0, 90.0), List.of(180.0, -90.0),
				List.of(179.0, -90.0), List.of(180.0, 90.0)))).problems("/boundary")).isEmpty();
	}

	@Test
	void aRingAcrossTheAntimeridianIsRefusedAndASplitOneIsNot() {
		List<List<Double>> across = List.of(List.of(179.5, 10.0), List.of(-179.5, 10.0), List.of(-179.5, 10.1),
				List.of(179.5, 10.1), List.of(179.5, 10.0));
		assertThat(ZoneBoundary.polygon(List.of(across)).problems("/boundary"))
			.containsExactly(new InputError("/boundary/coordinates/0/1", "crosses_antimeridian"));
		List<List<Double>> east = List.of(List.of(179.5, 10.0), List.of(180.0, 10.0), List.of(180.0, 10.1),
				List.of(179.5, 10.1), List.of(179.5, 10.0));
		List<List<Double>> west = List.of(List.of(-180.0, 10.0), List.of(-179.5, 10.0), List.of(-179.5, 10.1),
				List.of(-180.0, 10.1), List.of(-180.0, 10.0));
		assertThat(ZoneBoundary.multiPolygon(List.of(List.of(east), List.of(west))).problems("/boundary")).isEmpty();
	}

	@Test
	void moreThanTheLimitOfPositionsIsRefused() {
		List<List<Double>> ring = new ArrayList<>();
		for (int i = 0; i < ZoneBoundary.MAX_POSITIONS; i++) {
			ring.add(List.of(40.0 + i * 1e-6, 10.0));
		}
		ring.add(List.of(40.0, 10.0));
		assertThat(ZoneBoundary.polygon(List.of(ring)).problems("/boundary"))
			.containsExactly(new InputError("/boundary/coordinates", "too_many_positions"));
		assertThat(ZoneBoundary.polygon(List.of(ring.subList(0, ZoneBoundary.MAX_POSITIONS - 1))).positions())
			.isEqualTo(ZoneBoundary.MAX_POSITIONS - 1);
	}

	@Test
	void theHashIsTheSha256OfTheCompactGeoJsonOfAMultiPolygon() {
		ZoneBoundary boundary = ZoneBoundary.polygon(List.of(SQUARE));
		assertThat(boundary.geoJson()).isEqualTo(
				"{\"type\":\"MultiPolygon\",\"coordinates\":[[[[40.0,10.0],[40.1,10.0],[40.1,10.1],[40.0,10.1],[40.0,10.0]]]]}");
		assertThat(boundary.hash()).matches("[0-9a-f]{64}")
			.isEqualTo(ZoneBoundary.fromGeoJson(
					"{\"type\":\"MultiPolygon\",\"coordinates\":[[[[40,10],[40.1,10],[40.1,10.1],[40,10.1],[40,10]]]]}")
				.hash())
			.isNotEqualTo(ZoneBoundary.polygon(List.of(SQUARE.reversed())).hash());
	}

	@Test
	void aPositionIsALongitudeAndALatitude() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> ZoneBoundary.polygon(List.of(List.of(List.of(40.0, 10.0, 5.0)))));
		assertThatIllegalArgumentException().isThrownBy(() -> ZoneBoundary.multiPolygon(List.of()));
	}

}
