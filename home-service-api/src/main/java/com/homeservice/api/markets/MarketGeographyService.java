package com.homeservice.api.markets;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.markets.MarketSetupTables.GeographyContext;
import com.homeservice.api.markets.MarketSetupTables.GeographyEvent;
import com.homeservice.api.markets.MarketSetupTables.GeographyStatus;
import com.homeservice.api.markets.persistence.CityEntity;
import com.homeservice.api.markets.persistence.CityRepository;
import com.homeservice.api.markets.persistence.CoverageZoneEntity;
import com.homeservice.api.markets.persistence.CoverageZoneRepository;
import com.homeservice.api.markets.persistence.GoLiveRequestEntity;
import com.homeservice.api.markets.persistence.GoLiveRequestRepository;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.markets.persistence.SubCityEntity;
import com.homeservice.api.markets.persistence.SubCityRepository;
import com.homeservice.api.markets.persistence.TranslatedName;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTable;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The current market's cities, sub-cities and coverage zones as staff set them up in Admin
 * (markets.yaml, CITIES; Design §13.4 item 5, §13.5). They are records, not settings versions:
 * never deleted, only deactivated; each change is made with the record's lockVersion, a change of
 * {@code active} is a transition in the status history, and every change is audited, a zone's
 * boundary as the SHA-256 of its canonical GeoJSON, never the geometry itself.
 * <p>
 * Every write is a set-up write (LOCK ORDER): it takes the market row FOR SHARE first and decides
 * under that lock, from the locked row, whether the market is DRAFT or LIVE (and so who holds the
 * permissions, {@link MarketSetupAccess}); then its own rows, then the status history, with the
 * audit last. Reads need {@code markets.view-setup} in the market, or are the owner account's while
 * the market has a PENDING go-live request (GO-LIVE).
 * <p>
 * Zone boundaries are PostGIS geometries that no entity maps ({@link CoverageZoneEntity}), so zones
 * are written with SQL, each statement restricted to the current market. A boundary is stored as a
 * MultiPolygon in right-hand order (RFC 7946 §3.1.6: either order is accepted).
 * <p>
 * OPEN-QUESTION (P1.Y0-C Q12, https://github.com/zekariass/home-service/pull/109): whether changes to
 * a LIVE market's cities and zones are versioned with an effective time. Placeholder: a change takes
 * effect at once, on a live market too, and is audited.
 */
@Service
public class MarketGeographyService {

	private static final String NOT_FOUND_CITY = "The market has no city with this ID.";

	private final MarketRepository markets;

	private final CityRepository cities;

	private final SubCityRepository subCities;

	private final CoverageZoneRepository zones;

	private final GoLiveRequestRepository requests;

	private final MarketSetupAccess access;

	private final MarketRowLocks locks;

	private final MarketSetupIdempotency idempotency;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final TransactionTemplate transactions;

	MarketGeographyService(MarketRepository markets, CityRepository cities, SubCityRepository subCities,
			CoverageZoneRepository zones, GoLiveRequestRepository requests, MarketSetupAccess access,
			MarketRowLocks locks, MarketSetupIdempotency idempotency, StatusHistory history, AuditLog audit,
			ApplicationEventPublisher events, JdbcClient jdbc, Clock clock, TransactionTemplate transactions) {
		this.markets = markets;
		this.cities = cities;
		this.subCities = subCities;
		this.zones = zones;
		this.requests = requests;
		this.access = access;
		this.locks = locks;
		this.idempotency = idempotency;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.jdbc = jdbc;
		this.clock = clock;
		this.transactions = transactions;
	}

	/** A text in one language as staff edit it (markets.yaml AdminMarketText). */
	public record Text(String language, String text, boolean needsReview) {

	}

	/** A city as staff see it (markets.yaml AdminCity). */
	public record CityView(UUID id, String name, List<Text> names, String timeZone, boolean active, long lockVersion,
			Instant createdAt, Instant updatedAt) {

	}

	/** A sub-city as staff see it (markets.yaml AdminSubCity). */
	public record SubCityView(UUID id, UUID cityId, String name, List<Text> names, boolean active, long lockVersion,
			Instant createdAt, Instant updatedAt) {

	}

	/** A coverage zone as staff see it, with its boundary in right-hand order (markets.yaml AdminCoverageZone). */
	public record ZoneView(UUID id, UUID cityId, String name, List<Text> names, boolean illustrative, boolean active,
			ZoneBoundary boundary, String boundaryHash, long lockVersion, Instant createdAt, Instant updatedAt) {

	}

	/** A city's names, time zone and whether it is served (AdminCityInput, AdminCityUpdate). */
	public record CityInput(String name, List<Text> names, String timeZone, boolean active) {

	}

	/** A sub-city's names and whether it is served (AdminSubCityInput, AdminSubCityUpdate). */
	public record SubCityInput(String name, List<Text> names, boolean active) {

	}

	/** A zone's names, flags and boundary (AdminCoverageZoneInput, AdminCoverageZoneUpdate). */
	public record ZoneInput(String name, List<Text> names, boolean illustrative, boolean active, ZoneBoundary boundary) {

	}

	// --- cities ---

	/** Every city of the market, active or not, by name (markets.yaml listAdminCities). */
	@Transactional(readOnly = true)
	public List<CityView> cities() {
		requireReadable();
		return this.cities.findAllByOrderByName().stream().map(MarketGeographyService::view).toList();
	}

	/** One city of the market, active or not. */
	@Transactional(readOnly = true)
	public CityView city(UUID cityId) {
		requireReadable();
		return view(this.cities.findById(cityId).orElseThrow(() -> MarketSetupException.notFound(NOT_FOUND_CITY)));
	}

	/**
	 * Adds a city (markets.yaml createAdminCity). A repeated call with the same Idempotency-Key
	 * returns the city it made.
	 * @return the city's ID
	 */
	public UUID createCity(CityInput input, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = claim(staff, "createAdminCity", call);
		return this.idempotency.execute(claim, () -> inTransaction(() -> {
			MarketEntity market = writable(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			requireAcceptable("The city is not acceptable.", cityProblems(market, input, null));
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			CityEntity city = new CityEntity(input.name(), ZoneId.of(input.timeZone()), input.active());
			city.replaceNames(translated(input.names()));
			city = saveCity(city);
			UUID cityId = Objects.requireNonNull(city.getId());
			this.idempotency.record(claim, cityId, marketId);
			this.history.recordTransition(StatusChange.created(MarketSetupTables.CITY_RECORD, cityId, marketId,
					GeographyStatus.of(input.active()), "CREATE", actor, MarketSetupService.SOURCE, null, now));
			this.audit.append(new AuditRecord(actor, "markets.city.created", MarketSetupTables.CITY_RECORD,
					cityId.toString(), marketId, cityDetails(city)));
			return cityId;
		}));
	}

	/** Replaces a city's names, time zone and {@code active} flag (markets.yaml updateAdminCity). */
	public void updateCity(UUID cityId, long lockVersion, CityInput input) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		this.transactions.executeWithoutResult(transaction -> {
			MarketEntity market = writable(marketId);
			CityEntity city = this.cities.findById(cityId)
				.orElseThrow(() -> MarketSetupException.notFound(NOT_FOUND_CITY));
			requireVersion(city.getVersion(), lockVersion);
			requireAcceptable("The city is not acceptable.", cityProblems(market, input, cityId));
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			boolean wasActive = city.isActive();
			city.rename(input.name());
			city.moveToTimeZone(ZoneId.of(input.timeZone()));
			city.replaceNames(translated(input.names()));
			if (input.active()) {
				city.activate();
			}
			else {
				city.deactivate();
			}
			city = saveCity(city);
			recordActiveChange(MarketSetupTables.CITY, cityId, marketId, wasActive, input.active(), actor,
					Objects.requireNonNull(city.getCreatedAt()), now);
			Map<String, Object> details = cityDetails(city);
			details.put("previousActive", wasActive);
			this.audit.append(new AuditRecord(actor, "markets.city.updated", MarketSetupTables.CITY_RECORD,
					cityId.toString(), marketId, details));
		});
	}

	// --- sub-cities ---

	/** Every sub-city of a city of the market, active or not, by name (markets.yaml listAdminSubCities). */
	@Transactional(readOnly = true)
	public List<SubCityView> subCities(UUID cityId) {
		requireReadable();
		requireCity(cityId);
		return this.subCities.findByCityIdOrderByName(cityId).stream().map(MarketGeographyService::view).toList();
	}

	/** One sub-city of a city of the market, active or not. */
	@Transactional(readOnly = true)
	public SubCityView subCity(UUID cityId, UUID subCityId) {
		requireReadable();
		return view(subCityOf(cityId, subCityId));
	}

	/**
	 * Adds a sub-city to a city of the market (markets.yaml createAdminSubCity). A repeated call with
	 * the same Idempotency-Key returns the sub-city it made.
	 * @return the sub-city's ID
	 */
	public UUID createSubCity(UUID cityId, SubCityInput input, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = claim(staff, "createAdminSubCity", call);
		return this.idempotency.execute(claim, () -> inTransaction(() -> {
			MarketEntity market = writable(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			requireCity(cityId);
			requireAcceptable("The sub-city is not acceptable.", subCityProblems(market, cityId, input, null));
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			SubCityEntity subCity = new SubCityEntity(cityId, input.name(), input.active());
			subCity.replaceNames(translated(input.names()));
			subCity = saveSubCity(subCity);
			UUID subCityId = Objects.requireNonNull(subCity.getId());
			this.idempotency.record(claim, subCityId, marketId);
			this.history.recordTransition(StatusChange.created(MarketSetupTables.SUB_CITY_RECORD, subCityId, marketId,
					GeographyStatus.of(input.active()), "CREATE", actor, MarketSetupService.SOURCE, null, now));
			this.audit.append(new AuditRecord(actor, "markets.sub-city.created", MarketSetupTables.SUB_CITY_RECORD,
					subCityId.toString(), marketId, subCityDetails(subCity)));
			return subCityId;
		}));
	}

	/** Replaces a sub-city's names and {@code active} flag (markets.yaml updateAdminSubCity). */
	public void updateSubCity(UUID cityId, UUID subCityId, long lockVersion, SubCityInput input) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		this.transactions.executeWithoutResult(transaction -> {
			MarketEntity market = writable(marketId);
			SubCityEntity subCity = subCityOf(cityId, subCityId);
			requireVersion(subCity.getVersion(), lockVersion);
			requireAcceptable("The sub-city is not acceptable.", subCityProblems(market, cityId, input, subCityId));
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			boolean wasActive = subCity.isActive();
			subCity.rename(input.name());
			subCity.replaceNames(translated(input.names()));
			if (input.active()) {
				subCity.activate();
			}
			else {
				subCity.deactivate();
			}
			subCity = saveSubCity(subCity);
			recordActiveChange(MarketSetupTables.SUB_CITY, subCityId, marketId, wasActive, input.active(), actor,
					Objects.requireNonNull(subCity.getCreatedAt()), now);
			Map<String, Object> details = subCityDetails(subCity);
			details.put("previousActive", wasActive);
			this.audit.append(new AuditRecord(actor, "markets.sub-city.updated", MarketSetupTables.SUB_CITY_RECORD,
					subCityId.toString(), marketId, details));
		});
	}

	// --- coverage zones ---

	/**
	 * Every coverage zone of the market, or of one of its cities, active or not, ordered by city
	 * name and then zone name, with its boundary (markets.yaml listAdminCoverageZones).
	 */
	@Transactional(readOnly = true)
	public List<ZoneView> zones(Optional<UUID> cityId) {
		UUID marketId = requireReadable();
		cityId.ifPresent(this::requireCity);
		Map<UUID, String> cityNames = this.cities.findAll()
			.stream()
			.collect(Collectors.toMap(city -> Objects.requireNonNull(city.getId()), CityEntity::getName));
		// The zones first, then their boundaries: a zone committed between the two statements is in
		// the boundaries but not the list, never the other way round (zones are never deleted).
		List<CoverageZoneEntity> found = cityId.map(this.zones::findByCityIdOrderByName)
			.orElseGet(this.zones::findAllByOrderByName);
		Map<UUID, ZoneBoundary> boundaries = boundaries(marketId, cityId.orElse(null), null);
		return found.stream()
			.sorted(Comparator.comparing((CoverageZoneEntity zone) -> cityNames.getOrDefault(zone.getCityId(), ""))
				.thenComparing(CoverageZoneEntity::getName))
			.map(zone -> view(zone, Objects.requireNonNull(boundaries.get(zone.getId()))))
			.toList();
	}

	/** One coverage zone of the market, active or not. */
	@Transactional(readOnly = true)
	public ZoneView zone(UUID zoneId) {
		UUID marketId = requireReadable();
		CoverageZoneEntity zone = this.zones.findById(zoneId)
			.orElseThrow(() -> MarketSetupException.notFound("The market has no coverage zone with this ID."));
		return view(zone, Objects.requireNonNull(boundaries(marketId, null, zoneId).get(zoneId)));
	}

	/**
	 * Draws a coverage zone in a city of the market (markets.yaml createAdminCoverageZone). A
	 * repeated call with the same Idempotency-Key returns the zone it made. Publishes
	 * {@link CoverageZoneChanged}.
	 * @return the zone's ID
	 */
	public UUID createZone(UUID cityId, ZoneInput input, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = claim(staff, "createAdminCoverageZone", call);
		return this.idempotency.execute(claim, () -> inTransaction(() -> {
			MarketEntity market = writable(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			List<InputError> errors = new ArrayList<>();
			boolean cityKnown = this.cities.findById(cityId).isPresent();
			if (!cityKnown) {
				errors.add(new InputError("/cityId", "unknown_city"));
			}
			String hash = zoneProblems(market, marketId, cityKnown ? cityId : null, input, null, errors);
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			UUID zoneId = UuidV7.next();
			Timestamp at = Timestamp.from(now);
			try {
				this.jdbc.sql("""
						insert into coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
						created_at, updated_at)
						values (:id, :marketId, :cityId, :name, %s, :illustrative, :active, 0, :at, :at)"""
					.formatted(STORED_BOUNDARY))
					.param("id", zoneId)
					.param("marketId", marketId)
					.param("cityId", cityId)
					.param("name", input.name())
					.param("boundary", input.boundary().geoJson())
					.param("illustrative", input.illustrative())
					.param("active", input.active())
					.param("at", at)
					.update();
			}
			catch (DataIntegrityViolationException ex) {
				// A concurrent zone of the city took the name after the check (UNIQUE (city_id, name)).
				throw nameTaken(ex, ZONE_NAME_KEY, "The coverage zone is not acceptable.");
			}
			insertZoneNames(zoneId, marketId, input.names());
			this.idempotency.record(claim, zoneId, marketId);
			this.history.recordTransition(StatusChange.created(MarketSetupTables.ZONE_RECORD, zoneId, marketId,
					GeographyStatus.of(input.active()), "CREATE", actor, MarketSetupService.SOURCE, null, now));
			this.audit.append(new AuditRecord(actor, "markets.coverage-zone.created", MarketSetupTables.ZONE_RECORD,
					zoneId.toString(), marketId, zoneDetails(cityId, input, hash)));
			this.events.publishEvent(new CoverageZoneChanged(UuidV7.next(), marketId, zoneId, cityId));
			return zoneId;
		}));
	}

	/**
	 * Replaces a zone's names, boundary and flags; its city never changes (markets.yaml
	 * updateAdminCoverageZone). Takes effect at once (Q12). Publishes {@link CoverageZoneChanged}.
	 */
	public void updateZone(UUID zoneId, long lockVersion, ZoneInput input) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		this.transactions.executeWithoutResult(transaction -> {
			MarketEntity market = writable(marketId);
			StoredZone current = this.jdbc.sql("""
					select city_id, active, version, created_at, %s as boundary from coverage_zones
					where id = :id and market_id = :marketId""".formatted(RETURNED_BOUNDARY))
				.param("id", zoneId)
				.param("marketId", marketId)
				.query((row, number) -> new StoredZone(row.getObject("city_id", UUID.class), row.getBoolean("active"),
						row.getLong("version"), row.getTimestamp("created_at").toInstant(),
						ZoneBoundary.fromGeoJson(row.getString("boundary"))))
				.optional()
				.orElseThrow(() -> MarketSetupException.notFound("The market has no coverage zone with this ID."));
			requireVersion(current.version(), lockVersion);
			List<InputError> errors = new ArrayList<>();
			String hash = zoneProblems(market, marketId, current.cityId(), input, zoneId, errors);
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			int updated;
			try {
				updated = this.jdbc.sql("""
						update coverage_zones set name = :name, boundary = %s, illustrative = :illustrative,
						active = :active, version = version + 1, updated_at = :at
						where id = :id and market_id = :marketId and version = :version""".formatted(STORED_BOUNDARY))
					.param("name", input.name())
					.param("boundary", input.boundary().geoJson())
					.param("illustrative", input.illustrative())
					.param("active", input.active())
					.param("at", Timestamp.from(now))
					.param("id", zoneId)
					.param("marketId", marketId)
					.param("version", lockVersion)
					.update();
			}
			catch (DataIntegrityViolationException ex) {
				throw nameTaken(ex, ZONE_NAME_KEY, "The coverage zone is not acceptable.");
			}
			if (updated == 0) {
				throw MarketSetupException.concurrentChange();
			}
			this.jdbc.sql("""
					delete from coverage_zone_names where coverage_zone_id in
					(select id from coverage_zones where id = :id and market_id = :marketId)""")
				.param("id", zoneId)
				.param("marketId", marketId)
				.update();
			insertZoneNames(zoneId, marketId, input.names());
			recordActiveChange(MarketSetupTables.ZONE, zoneId, marketId, current.active(), input.active(), actor,
					current.createdAt(), now);
			Map<String, Object> details = zoneDetails(current.cityId(), input, hash);
			details.put("previousActive", current.active());
			details.put("previousBoundaryHash", current.boundary().hash());
			this.audit.append(new AuditRecord(actor, "markets.coverage-zone.updated", MarketSetupTables.ZONE_RECORD,
					zoneId.toString(), marketId, details));
			this.events.publishEvent(new CoverageZoneChanged(UuidV7.next(), marketId, zoneId, current.cityId()));
		});
	}

	/** The geometry as stored: a MultiPolygon in WGS 84, right-hand order, from the GeoJSON parameter. */
	private static final String STORED_BOUNDARY = "ST_Multi(ST_ForcePolygonCCW(ST_SetSRID(ST_GeomFromGeoJSON(:boundary), 4326)))";

	/** The stored geometry as returned: right-hand order, whatever order a seed migration used. */
	private static final String RETURNED_BOUNDARY = "ST_AsGeoJSON(ST_ForcePolygonCCW(boundary))";

	private record StoredZone(UUID cityId, boolean active, long version, Instant createdAt, ZoneBoundary boundary) {

	}

	/**
	 * Adds what is wrong with a zone to {@code errors} and throws them, or returns the hash of the
	 * boundary as it will be stored. The boundary's own checks come first ({@link ZoneBoundary});
	 * only a boundary that passes them is checked by PostGIS ({@code ST_IsValid}), which gives the
	 * reason in the problem's detail.
	 */
	private String zoneProblems(MarketEntity market, UUID marketId, @Nullable UUID cityId, ZoneInput input,
			@Nullable UUID self, List<InputError> errors) {
		errors.addAll(textProblems(market, input.names()));
		if (cityId != null && zoneNameTaken(marketId, cityId, input.name(), self)) {
			errors.add(new InputError("/name", "name_taken"));
		}
		List<InputError> boundaryErrors = input.boundary().problems("/boundary");
		errors.addAll(boundaryErrors);
		if (!boundaryErrors.isEmpty()) {
			requireAcceptable("The coverage zone is not acceptable.", errors);
		}
		Validity validity = validity(input.boundary());
		if (!validity.valid()) {
			errors.add(new InputError("/boundary", "invalid_geometry"));
			throw MarketSetupException.invalid(
					"The coverage zone is not acceptable. The boundary is not a valid geometry: " + validity.reason(),
					errors);
		}
		requireAcceptable("The coverage zone is not acceptable.", errors);
		return validity.hash();
	}

	private record Validity(boolean valid, String reason, String hash) {

	}

	/**
	 * PostGIS's verdict on the boundary (OGC simple features: no self-intersection, holes inside
	 * their outer ring, polygons that do not overlap) and the hash of the boundary as it will be
	 * stored. PostGIS refusing to read it at all is an invalid geometry too; the caller's transaction
	 * then rolls back with the 422, having written nothing.
	 */
	private Validity validity(ZoneBoundary boundary) {
		try {
			return this.jdbc.sql("""
					select ST_IsValid(g) as valid, ST_IsValidReason(g) as reason,
					ST_AsGeoJSON(ST_Multi(ST_ForcePolygonCCW(g))) as stored
					from (select ST_SetSRID(ST_GeomFromGeoJSON(:boundary), 4326) as g) as drawn""")
				.param("boundary", boundary.geoJson())
				.query((row, number) -> new Validity(row.getBoolean("valid"), row.getString("reason"),
						ZoneBoundary.fromGeoJson(row.getString("stored")).hash()))
				.single();
		}
		catch (DataAccessException ex) {
			return new Validity(false, "not readable as a geometry", "");
		}
	}

	private boolean zoneNameTaken(UUID marketId, UUID cityId, String name, @Nullable UUID self) {
		return this.jdbc.sql("""
				select count(*) from coverage_zones
				where market_id = :marketId and city_id = :cityId and name = :name and id <> :self""")
			.param("marketId", marketId)
			.param("cityId", cityId)
			.param("name", name)
			.param("self", (self != null) ? self : new UUID(0, 0))
			.query(Long.class)
			.single() > 0;
	}

	private void insertZoneNames(UUID zoneId, UUID marketId, List<Text> names) {
		for (Text text : names) {
			this.jdbc.sql("""
					insert into coverage_zone_names (coverage_zone_id, language_code, name, needs_review)
					select id, :language, :text, :needsReview from coverage_zones where id = :id and market_id = :marketId""")
				.param("language", text.language())
				.param("text", text.text())
				.param("needsReview", text.needsReview())
				.param("id", zoneId)
				.param("marketId", marketId)
				.update();
		}
	}

	/** Each zone's boundary, as returned: of the market, optionally of one city or one zone. */
	private Map<UUID, ZoneBoundary> boundaries(UUID marketId, @Nullable UUID cityId, @Nullable UUID zoneId) {
		String sql = "select id, " + RETURNED_BOUNDARY + " as boundary from coverage_zones where market_id = :marketId"
				+ ((cityId != null) ? " and city_id = :cityId" : "") + ((zoneId != null) ? " and id = :zoneId" : "");
		JdbcClient.StatementSpec statement = this.jdbc.sql(sql).param("marketId", marketId);
		if (cityId != null) {
			statement = statement.param("cityId", cityId);
		}
		if (zoneId != null) {
			statement = statement.param("zoneId", zoneId);
		}
		Map<UUID, ZoneBoundary> boundaries = new LinkedHashMap<>();
		statement.query((row, number) -> Map.entry(row.getObject("id", UUID.class),
				ZoneBoundary.fromGeoJson(row.getString("boundary"))))
			.list()
			.forEach(entry -> boundaries.put(entry.getKey(), entry.getValue()));
		return boundaries;
	}

	// --- shared ---

	/**
	 * The current market for a read: {@code markets.view-setup} in it, or the owner account while
	 * it has a PENDING go-live request (markets.yaml, GO-LIVE: the owner reads the set-up under
	 * review).
	 * @return the market's ID
	 */
	private UUID requireReadable() {
		UUID marketId = MarketScope.require();
		this.access.staff();
		MarketEntity market = this.markets.findById(marketId)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
		if (this.access.holds(MarketStatus.of(market.isActive()), MarketSetupAccess.VIEW_SETUP)) {
			return marketId;
		}
		if (this.access.isOwnerAccount() && this.requests.findByStatus(GoLiveRequestEntity.Status.PENDING).isPresent()) {
			return marketId;
		}
		throw MarketSetupException.permissionDenied();
	}

	/**
	 * A set-up write's first step: the market row FOR SHARE, then the permissions under the status
	 * the locking statement returned ({@code markets.manage-setup} and {@code markets.view-setup}).
	 */
	private MarketEntity writable(UUID marketId) {
		MarketEntity market = this.locks.forShare(marketId);
		this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.MANAGE_SETUP,
				MarketSetupAccess.VIEW_SETUP);
		return market;
	}

	private void requireCity(UUID cityId) {
		if (this.cities.findById(cityId).isEmpty()) {
			throw MarketSetupException.notFound(NOT_FOUND_CITY);
		}
	}

	private SubCityEntity subCityOf(UUID cityId, UUID subCityId) {
		return this.subCities.findById(subCityId)
			.filter(subCity -> subCity.getCityId().equals(cityId))
			.orElseThrow(() -> MarketSetupException.notFound("The city has no sub-city with this ID."));
	}

	private List<InputError> cityProblems(MarketEntity market, CityInput input, @Nullable UUID self) {
		List<InputError> errors = new ArrayList<>();
		if (this.cities.findByName(input.name()).filter(other -> !Objects.equals(other.getId(), self)).isPresent()) {
			errors.add(new InputError("/name", "name_taken"));
		}
		errors.addAll(textProblems(market, input.names()));
		if (!GeneralSettingsRules.isRegionZone(input.timeZone())) {
			errors.add(new InputError("/timeZone", "unknown_time_zone"));
		}
		return errors;
	}

	private List<InputError> subCityProblems(MarketEntity market, UUID cityId, SubCityInput input,
			@Nullable UUID self) {
		List<InputError> errors = new ArrayList<>();
		if (this.subCities.findByCityIdAndName(cityId, input.name())
			.filter(other -> !Objects.equals(other.getId(), self))
			.isPresent()) {
			errors.add(new InputError("/name", "name_taken"));
		}
		errors.addAll(textProblems(market, input.names()));
		return errors;
	}

	/** Each text in a language of the market, at most one per language (AdminMarketTexts). */
	private static List<InputError> textProblems(MarketEntity market, List<Text> names) {
		Set<String> enabled = market.getLanguages().stream().map(LanguageEntity::getCode).collect(Collectors.toSet());
		List<InputError> errors = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < names.size(); i++) {
			String language = names.get(i).language();
			if (!seen.add(language)) {
				errors.add(new InputError("/names/" + i + "/language", "duplicate_language"));
			}
			else if (!enabled.contains(language)) {
				errors.add(new InputError("/names/" + i + "/language", "language_not_enabled"));
			}
		}
		return errors;
	}

	private static void requireAcceptable(String detail, List<InputError> errors) {
		if (!errors.isEmpty()) {
			throw MarketSetupException.invalid(detail, errors);
		}
	}

	private static void requireVersion(long current, long lockVersion) {
		if (current != lockVersion) {
			throw MarketSetupException.concurrentChange();
		}
	}

	/**
	 * Records a change of {@code active} as a transition of the record's table. A record seeded by
	 * a migration (or inserted by SQL) has no history yet: its current status becomes its first
	 * entry, as {@link MarketStatusHistorySeed} does for markets, so the change continues it.
	 */
	private void recordActiveChange(TransitionTable<GeographyStatus, GeographyEvent, GeographyContext> table,
			UUID recordId, UUID marketId, boolean from, boolean to, Actor actor, Instant createdAt, Instant now) {
		if (from == to) {
			return;
		}
		if (this.history.timeline(marketId, table.name(), recordId).isEmpty()) {
			this.history.recordTransition(StatusChange.created(table.name(), recordId, marketId,
					GeographyStatus.of(from), "SEED", MarketStatusHistorySeed.SEED, "migration",
					"Status of a record seeded without its history", createdAt));
		}
		TransitionResult<GeographyStatus, GeographyEvent> result = table.apply(GeographyStatus.of(from),
				to ? GeographyEvent.ACTIVATE : GeographyEvent.DEACTIVATE, actor, new GeographyContext());
		this.history.recordTransition(table.name(), recordId, marketId, result, MarketSetupService.SOURCE, null,
				now);
	}

	private CityEntity saveCity(CityEntity city) {
		try {
			return this.cities.saveAndFlush(city);
		}
		catch (DataIntegrityViolationException ex) {
			// A concurrent city of the market took the name after the check (UNIQUE (market_id, name)).
			throw nameTaken(ex, CITY_NAME_KEY, "The city is not acceptable.");
		}
	}

	private SubCityEntity saveSubCity(SubCityEntity subCity) {
		try {
			return this.subCities.saveAndFlush(subCity);
		}
		catch (DataIntegrityViolationException ex) {
			throw nameTaken(ex, SUB_CITY_NAME_KEY, "The sub-city is not acceptable.");
		}
	}

	/** The unique constraints on the English names (PostgreSQL's names for {@code UNIQUE (..., name)}). */
	private static final String CITY_NAME_KEY = "cities_market_id_name_key";

	private static final String SUB_CITY_NAME_KEY = "sub_cities_city_id_name_key";

	private static final String ZONE_NAME_KEY = "coverage_zones_city_id_name_key";

	/**
	 * A 422 {@code name_taken} if the violated constraint is the name's unique constraint (a
	 * concurrent insert took the name after the check); any other violation is not the caller's
	 * input and is rethrown.
	 */
	private static RuntimeException nameTaken(DataIntegrityViolationException ex, String constraint, String detail) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			String message = cause.getMessage();
			if (message != null && message.contains("\"" + constraint + "\"")) {
				return MarketSetupException.invalid(detail, "/name", "name_taken");
			}
		}
		return ex;
	}

	private static MarketSetupIdempotency.Claim claim(UUID staff, String operation, IdempotentCall call) {
		return new MarketSetupIdempotency.Claim(staff, operation, call.key(), call.requestHash());
	}

	private UUID inTransaction(Supplier<UUID> work) {
		return Objects.requireNonNull(this.transactions.execute(transaction -> work.get()));
	}

	private static List<TranslatedName> translated(List<Text> names) {
		return names.stream().map(text -> new TranslatedName(text.language(), text.text(), text.needsReview())).toList();
	}

	private static List<Text> texts(Set<TranslatedName> names) {
		return names.stream()
			.sorted(Comparator.comparing(TranslatedName::getLanguageCode))
			.map(name -> new Text(name.getLanguageCode(), name.getName(), name.isNeedsReview()))
			.toList();
	}

	private static Map<String, Object> cityDetails(CityEntity city) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("name", city.getName());
		details.put("timeZone", city.getTimeZone().getId());
		details.put("active", city.isActive());
		details.put("languages", texts(city.getNames()).stream().map(Text::language).toList());
		return details;
	}

	private static Map<String, Object> subCityDetails(SubCityEntity subCity) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("cityId", subCity.getCityId().toString());
		details.put("name", subCity.getName());
		details.put("active", subCity.isActive());
		details.put("languages", texts(subCity.getNames()).stream().map(Text::language).toList());
		return details;
	}

	private static Map<String, Object> zoneDetails(UUID cityId, ZoneInput input, String boundaryHash) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("cityId", cityId.toString());
		details.put("name", input.name());
		details.put("illustrative", input.illustrative());
		details.put("active", input.active());
		details.put("languages", input.names().stream().map(Text::language).sorted().toList());
		details.put("boundaryHash", boundaryHash);
		return details;
	}

	private static CityView view(CityEntity city) {
		return new CityView(Objects.requireNonNull(city.getId()), city.getName(), texts(city.getNames()),
				city.getTimeZone().getId(), city.isActive(), city.getVersion(), Objects.requireNonNull(city.getCreatedAt()),
				Objects.requireNonNull(city.getUpdatedAt()));
	}

	private static SubCityView view(SubCityEntity subCity) {
		return new SubCityView(Objects.requireNonNull(subCity.getId()), subCity.getCityId(), subCity.getName(),
				texts(subCity.getNames()), subCity.isActive(), subCity.getVersion(),
				Objects.requireNonNull(subCity.getCreatedAt()), Objects.requireNonNull(subCity.getUpdatedAt()));
	}

	private static ZoneView view(CoverageZoneEntity zone, ZoneBoundary boundary) {
		return new ZoneView(Objects.requireNonNull(zone.getId()), zone.getCityId(), zone.getName(),
				texts(zone.getNames()), zone.isIllustrative(), zone.isActive(), boundary, boundary.hash(),
				zone.getVersion(), Objects.requireNonNull(zone.getCreatedAt()),
				Objects.requireNonNull(zone.getUpdatedAt()));
	}

}
