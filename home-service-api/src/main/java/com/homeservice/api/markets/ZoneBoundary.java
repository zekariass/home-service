package com.homeservice.api.markets;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.homeservice.api.markets.MarketSetupException.InputError;
import tools.jackson.databind.json.JsonMapper;

/**
 * A coverage zone's boundary as a GeoJSON MultiPolygon's coordinates (RFC 7946: WGS 84, longitude
 * then latitude; markets.yaml GeoJsonPolygon, GeoJsonMultiPolygon, CITIES): polygons, each its outer
 * ring first and then its holes, each ring a list of positions. A Polygon as drawn is one polygon
 * here; {@code drawnAsPolygon} keeps the JSON pointers of its problems those of the request.
 * <p>
 * {@link #problems} are the checks made before PostGIS sees the geometry, each with its pointer:
 * fewer than four positions, a ring not closed, a coordinate out of range ({@code invalid_geometry}),
 * an edge across the antimeridian ({@code crosses_antimeridian}) and the API limit on positions
 * ({@code too_many_positions}). The rest of OGC validity (self-intersection, holes outside their
 * outer ring, overlapping polygons) is PostGIS's {@code ST_IsValid}, in
 * {@code MarketGeographyService}.
 */
public record ZoneBoundary(List<List<List<List<Double>>>> coordinates, boolean drawnAsPolygon) {

	/**
	 * The most positions a boundary may have: an API limit, ILLUSTRATIVE until load-tested
	 * (markets.yaml createAdminCoverageZone, {@code too_many_positions}).
	 */
	public static final int MAX_POSITIONS = 10_000;

	private static final JsonMapper JSON = JsonMapper.shared();

	public ZoneBoundary {
		if (coordinates.isEmpty()) {
			throw new IllegalArgumentException("A boundary has at least one polygon");
		}
		for (List<List<List<Double>>> polygon : coordinates) {
			if (polygon.isEmpty()) {
				throw new IllegalArgumentException("A polygon has at least its outer ring");
			}
			for (List<List<Double>> ring : polygon) {
				for (List<Double> position : ring) {
					if (position.size() != 2 || position.stream().anyMatch(Objects::isNull)) {
						throw new IllegalArgumentException("A position is a longitude and a latitude");
					}
				}
			}
		}
		coordinates = coordinates.stream()
			.map(polygon -> polygon.stream().map(ring -> ring.stream().map(List::copyOf).toList()).toList())
			.toList();
	}

	/** A Polygon as drawn: its rings. */
	public static ZoneBoundary polygon(List<List<List<Double>>> rings) {
		return new ZoneBoundary(List.of(rings), true);
	}

	/** A MultiPolygon as drawn: its polygons. */
	public static ZoneBoundary multiPolygon(List<List<List<List<Double>>>> polygons) {
		return new ZoneBoundary(polygons, false);
	}

	/** A boundary as PostGIS writes it ({@code ST_AsGeoJSON} of a MultiPolygon). */
	@SuppressWarnings("unchecked")
	static ZoneBoundary fromGeoJson(String geoJson) {
		Map<String, Object> tree = JSON.readValue(geoJson, Map.class);
		if (!"MultiPolygon".equals(tree.get("type"))) {
			throw new IllegalStateException("A stored boundary is a MultiPolygon");
		}
		List<List<List<List<Number>>>> raw = (List<List<List<List<Number>>>>) tree.get("coordinates");
		return multiPolygon(raw.stream()
			.map(polygon -> polygon.stream()
				.map(ring -> ring.stream()
					.map(position -> position.stream().map(Number::doubleValue).toList())
					.toList())
				.toList())
			.toList());
	}

	/** The boundary as a compact GeoJSON MultiPolygon: {@code type}, then {@code coordinates}. */
	public String geoJson() {
		Map<String, Object> tree = new LinkedHashMap<>();
		tree.put("type", "MultiPolygon");
		tree.put("coordinates", this.coordinates);
		return JSON.writeValueAsString(tree);
	}

	/**
	 * SHA-256 (hex) of {@link #geoJson()}: of a stored boundary, the canonical GeoJSON that the API
	 * returns and the AuditLog records (markets.yaml AdminCoverageZone {@code boundaryHash}).
	 */
	public String hash() {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(geoJson().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The number of positions, every ring's closing one included. */
	public int positions() {
		return this.coordinates.stream()
			.flatMap(List::stream)
			.mapToInt(List::size)
			.sum();
	}

	/**
	 * What is wrong with the boundary before PostGIS checks it, each with its JSON pointer below
	 * {@code at} (the boundary's own pointer); empty if nothing is.
	 */
	List<InputError> problems(String at) {
		if (positions() > MAX_POSITIONS) {
			return List.of(new InputError(at + "/coordinates", "too_many_positions"));
		}
		List<InputError> errors = new ArrayList<>();
		for (int p = 0; p < this.coordinates.size(); p++) {
			List<List<List<Double>>> polygon = this.coordinates.get(p);
			for (int r = 0; r < polygon.size(); r++) {
				String ringAt = at + "/coordinates" + (this.drawnAsPolygon ? "" : "/" + p) + "/" + r;
				ringProblems(polygon.get(r), ringAt, errors);
			}
		}
		return errors;
	}

	private static void ringProblems(List<List<Double>> ring, String at, List<InputError> errors) {
		if (ring.size() < 4) {
			errors.add(new InputError(at, "invalid_geometry"));
			return;
		}
		boolean inRange = true;
		for (int i = 0; i < ring.size(); i++) {
			double longitude = ring.get(i).get(0);
			double latitude = ring.get(i).get(1);
			if (longitude < -180 || longitude > 180 || latitude < -90 || latitude > 90) {
				errors.add(new InputError(at + "/" + i, "invalid_geometry"));
				inRange = false;
			}
		}
		if (!inRange) {
			return;
		}
		if (!ring.getFirst().equals(ring.getLast())) {
			errors.add(new InputError(at, "invalid_geometry"));
			return;
		}
		// An edge more than 180 degrees of longitude long is a ring drawn across the antimeridian:
		// drawn straight in longitude it would go round the other side of the world instead.
		for (int i = 1; i < ring.size(); i++) {
			if (Math.abs(ring.get(i).get(0) - ring.get(i - 1).get(0)) > 180) {
				errors.add(new InputError(at + "/" + i, "crosses_antimeridian"));
				return;
			}
		}
	}

}
