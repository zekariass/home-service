package com.homeservice.api.assignment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Test data for the assignment module: ACTIVE cleaning providers of Ethiopia, written directly in
 * the provider module's tables (as {@code ProviderAvailabilityQueryIntegrationTest} seeds its
 * dataset), each eligible for the seeded {@code house-cleaning} service (the four checks of the
 * {@code standard} tier passed, the {@code cleaning} category activated, a {@code cleaner} skill),
 * covering the Bole zone, and available Monday to Saturday 08:00 to 18:00 in Addis Ababa. Fake data
 * only: obviously fake names and phone numbers, homes at made-up points around Bole. Deletes
 * everything it created, and every row assignment wrote for those providers and requests.
 */
final class AssignmentTestData {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	/** The illustrative Bole coverage zone of the Ethiopia seed. */
	static final UUID BOLE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	/** The illustrative Kirkos coverage zone of the Ethiopia seed. */
	static final UUID KIRKOS = UUID.fromString("01a2a7ec-220c-7a75-bcd7-7d9e226d490a");

	/** A made-up point in the Bole zone. */
	static final GeoPoint BOLE_PIN = new GeoPoint(8.995, 38.800);

	static final String SERVICE = "house-cleaning";

	static final Actor STAFF = Actor.staff("01a2b000-0000-7000-8000-00000000c1a5");

	/** The Uganda market of the seed (configured, not active): a second market for scoping tests. */
	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	private static final UUID CLEANING_CATEGORY = UUID.fromString("01a2a96c-a780-7003-8427-5be7586ae88c");

	private static final UUID ENHANCED_TIER = UUID.fromString("01a2a96c-a780-7002-bcd7-f8f6ddae6aca");

	private static final List<String> STANDARD_CHECKS = List.of("INTERVIEW_AND_SKILLS_ASSESSMENT",
			"IDENTITY_AND_DOCUMENT_VERIFICATION", "REFERENCE_CHECKS", "TRAINING");

	/** The two checks the enhanced-safeguarding tier needs beyond the standard ones (both vetting). */
	static final List<String> ENHANCED_CHECKS = List.of("POLICE_CLEARANCE", "HEALTH_CHECK");

	private static final AtomicInteger SEQUENCE = new AtomicInteger(ThreadLocalRandom.current().nextInt(1_000_000));

	final JdbcClient jdbc;

	private final CandidateTargets targets;

	private final List<UUID> providers = new ArrayList<>();

	private final List<UUID> requests = new ArrayList<>();

	private final List<UUID> offers = new ArrayList<>();

	private final List<UUID> services = new ArrayList<>();

	private final List<UUID> categories = new ArrayList<>();

	/**
	 * A random middle block for this instance's provider references, which have the contract's
	 * Reference format ({@code PV-XXXX-nnnn}; seeded city providers {@code PS-XXXX-nnnn}).
	 */
	private final String batch = String
		.format("%4s", Integer.toString(ThreadLocalRandom.current().nextInt(36 * 36 * 36 * 36), 36))
		.replace(' ', '0')
		.toUpperCase(java.util.Locale.ROOT);

	AssignmentTestData(ApplicationContext context) {
		this.jdbc = context.getBean(JdbcClient.class);
		this.targets = context.getBean(CandidateTargets.class);
	}

	/** What a provider looks like; {@link #cleaner} is the default. */
	record Spec(String firstName, @Nullable GeoPoint home, List<String> languages, @Nullable String level,
			List<UUID> coverage, boolean allChecksPassed, boolean available) {

		Spec home(@Nullable GeoPoint at) {
			return new Spec(this.firstName, at, this.languages, this.level, this.coverage, this.allChecksPassed,
					this.available);
		}

		Spec languages(String... codes) {
			return new Spec(this.firstName, this.home, List.of(codes), this.level, this.coverage, this.allChecksPassed,
					this.available);
		}

		Spec level(@Nullable String code) {
			return new Spec(this.firstName, this.home, this.languages, code, this.coverage, this.allChecksPassed,
					this.available);
		}

		Spec coverage(UUID... zones) {
			return new Spec(this.firstName, this.home, this.languages, this.level, List.of(zones), this.allChecksPassed,
					this.available);
		}

		Spec missingCheck() {
			return new Spec(this.firstName, this.home, this.languages, this.level, this.coverage, false, this.available);
		}

		Spec unavailable() {
			return new Spec(this.firstName, this.home, this.languages, this.level, this.coverage, this.allChecksPassed,
					false);
		}

	}

	static Spec cleaner(String firstName, GeoPoint home) {
		return new Spec(firstName, home, List.of("am"), "level-2", List.of(BOLE), true, true);
	}

	/** A point {@code northMeters} north and {@code eastMeters} east of {@code from} (small offsets). */
	static GeoPoint offset(GeoPoint from, double northMeters, double eastMeters) {
		double latitude = from.latitude() + northMeters / 111_320.0;
		double longitude = from.longitude() + eastMeters / (111_320.0 * Math.cos(Math.toRadians(from.latitude())));
		return new GeoPoint(Math.round(latitude * 1e6) / 1e6, Math.round(longitude * 1e6) / 1e6);
	}

	/** Writes one provider as the spec says. */
	UUID provider(Spec spec, Instant now) {
		UUID id = UuidV7.next();
		int n = SEQUENCE.incrementAndGet() % 10_000_000;
		Timestamp at = Timestamp.from(now);
		this.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, home_latitude, home_longitude,
				    home_location_updated_at, created_by_type, version, created_at, updated_at)
				values (:id, :market, :reference, 'ACTIVE', :now, 'WALK_IN', 'Test Provider ' || :firstName, :firstName,
				    :phone, cast(:languages as varchar(3)[]), '{cleaning}', :latitude, :longitude,
				    cast(:homeUpdatedAt as timestamptz), 'SYSTEM', 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("reference", "PV-" + this.batch + "-" + String.format("%04d", n % 10_000))
			.param("firstName", spec.firstName())
			.param("phone", "+2517" + String.format("%08d", n))
			.param("languages", "{" + String.join(",", spec.languages()) + "}")
			.param("latitude", (spec.home() != null) ? spec.home().latitude() : null)
			.param("longitude", (spec.home() != null) ? spec.home().longitude() : null)
			.param("homeUpdatedAt", (spec.home() != null) ? at : null)
			.param("now", at)
			.update();
		this.providers.add(id);
		for (UUID zone : spec.coverage()) {
			this.jdbc.sql("""
					insert into provider_zones (id, market_id, provider_id, kind, coverage_zone_id, version, created_at,
					    updated_at)
					values (:id, :market, :provider, 'COVERAGE', :zone, 0, :now, :now)""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("provider", id)
				.param("zone", zone)
				.param("now", at)
				.update();
		}
		this.jdbc.sql("""
				insert into provider_skills (id, market_id, provider_id, skill_code, category_code, certification_level,
				    recorded_by_type, recorded_at, version, created_at, updated_at)
				values (:id, :market, :provider, 'cleaner', 'cleaning', :level, 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", id)
			.param("level", spec.level())
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_category_activations (id, market_id, provider_id, category_code, active,
				    activated_by_type, activated_at, version, created_at, updated_at)
				values (:id, :market, :provider, 'cleaning', true, 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", id)
			.param("now", at)
			.update();
		List<String> checks = spec.allChecksPassed() ? STANDARD_CHECKS : STANDARD_CHECKS.subList(0, 3);
		for (String stage : checks) {
			this.jdbc.sql("""
					insert into provider_stage_records (id, market_id, provider_id, stage, outcome, recorded_by_type,
					    recorded_at, version, created_at, updated_at)
					values (:id, :market, :provider, :stage, 'PASSED', 'SYSTEM', :now, 0, :now, :now)""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("provider", id)
				.param("stage", stage)
				.param("now", at)
				.update();
		}
		this.jdbc.sql("""
				insert into provider_availabilities (id, market_id, provider_id, time_zone, changed_at, updated_by_type,
				    version, created_at, updated_at)
				values (:id, :market, :provider, 'Africa/Addis_Ababa', :now, 'SYSTEM', 1, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", id)
			.param("now", at)
			.update();
		if (spec.available()) {
			this.jdbc.sql("""
					insert into provider_weekly_slots (id, market_id, provider_id, weekday, start_time, end_time, version,
					    created_at, updated_at)
					select gen_random_uuid(), :market, :provider, day, time '08:00', time '18:00', 0, :now, :now
					from unnest(array['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY']) as day""")
				.param("market", ETHIOPIA)
				.param("provider", id)
				.param("now", at)
				.update();
		}
		return id;
	}

	/**
	 * Writes {@code count} cleaners in a few statements, their homes spread uniformly over a square
	 * of about 30 km around Bole (a launch-city-sized area), half of them covering Bole, and each
	 * with 1 of the 3 certification levels.
	 */
	List<UUID> seedCity(int count, Instant now) {
		Timestamp at = Timestamp.from(now);
		String prefix = "PS-" + this.batch + "-";
		this.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, home_latitude, home_longitude,
				    home_location_updated_at, created_by_type, version, created_at, updated_at)
				select gen_random_uuid(), :market, :prefix || lpad(n::text, 4, '0'), 'ACTIVE', :now, 'WALK_IN',
				    'Test Provider Seed', 'Seed', '+2518' || lpad((n + :offset)::text, 8, '0'),
				    case when n % 3 = 0 then '{en}'::varchar(3)[] else '{am,en}'::varchar(3)[] end, '{cleaning}',
				    round((8.995 + (random() - 0.5) * 0.27)::numeric, 6), round((38.800 + (random() - 0.5) * 0.27)::numeric, 6),
				    :now, 'SYSTEM', 0, :now, :now
				from generate_series(1, :count) as n""")
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("offset", SEQUENCE.addAndGet(count) % 10_000_000)
			.param("now", at)
			.param("count", count)
			.update();
		List<UUID> ids = this.jdbc.sql("select id from providers where market_id = :market and reference like :pattern")
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.query(UUID.class)
			.list();
		this.providers.addAll(ids);
		String mine = " from providers p where p.market_id = :market and p.reference like :pattern";
		this.jdbc.sql("""
				insert into provider_zones (id, market_id, provider_id, kind, coverage_zone_id, version, created_at,
				    updated_at)
				select gen_random_uuid(), p.market_id, p.id, 'COVERAGE', :zone, 0, :now, :now""" + mine
				+ " and substr(p.reference, length(:prefix) + 1)::int % 2 = 0")
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("zone", BOLE)
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_skills (id, market_id, provider_id, skill_code, category_code, certification_level,
				    recorded_by_type, recorded_at, version, created_at, updated_at)
				select gen_random_uuid(), p.market_id, p.id, 'cleaner', 'cleaning',
				    'level-' || (substr(p.reference, length(:prefix) + 1)::int % 3 + 1), 'SYSTEM', :now, 0, :now, :now"""
				+ mine)
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_category_activations (id, market_id, provider_id, category_code, active,
				    activated_by_type, activated_at, version, created_at, updated_at)
				select gen_random_uuid(), p.market_id, p.id, 'cleaning', true, 'SYSTEM', :now, 0, :now, :now""" + mine)
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_stage_records (id, market_id, provider_id, stage, outcome, recorded_by_type,
				    recorded_at, version, created_at, updated_at)
				select gen_random_uuid(), p.market_id, p.id, stage, 'PASSED', 'SYSTEM', :now, 0, :now, :now
				from providers p, unnest(cast(:stages as varchar(40)[])) as stage
				where p.market_id = :market and p.reference like :pattern""")
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("stages", "{" + String.join(",", STANDARD_CHECKS) + "}")
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_availabilities (id, market_id, provider_id, time_zone, changed_at, updated_by_type,
				    version, created_at, updated_at)
				select gen_random_uuid(), p.market_id, p.id, 'Africa/Addis_Ababa', :now, 'SYSTEM', 1, :now, :now""" + mine)
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("now", at)
			.update();
		this.jdbc.sql("""
				insert into provider_weekly_slots (id, market_id, provider_id, weekday, start_time, end_time, version,
				    created_at, updated_at)
				select gen_random_uuid(), p.market_id, p.id, day, time '08:00', time '18:00', 0, :now, :now
				from providers p, unnest(array['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY']) as day
				where p.market_id = :market and p.reference like :pattern""")
			.param("market", ETHIOPIA)
			.param("prefix", prefix)
			.param("pattern", prefix + "%")
			.param("now", at)
			.update();
		return ids;
	}

	/** Records a REQUEST target for the house-cleaning service at the pin, as booking would. */
	UUID requestTarget(@Nullable GeoPoint pin, @Nullable UUID zone, String riskTierCode, @Nullable UUID customerId,
			String... languages) {
		return requestTarget(SERVICE, pin, zone, riskTierCode, customerId, languages);
	}

	/** Records a REQUEST target for this service at the pin, with the tier booking recorded. */
	UUID requestTarget(String serviceCode, @Nullable GeoPoint pin, @Nullable UUID zone, String riskTierCode,
			@Nullable UUID customerId, String... languages) {
		UUID requestId = UuidV7.next();
		this.requests.add(requestId);
		MarketScope.run(ETHIOPIA, () -> this.targets.record(new NewCandidateTarget(requestId, serviceCode, "regular",
				riskTierCode, pin, zone, List.of(languages), customerId), STAFF));
		return requestId;
	}

	/**
	 * An active service of the cleaning category in the catalogue's enhanced-safeguarding tier (the
	 * seed has none), with fake texts; deleted by {@link #deleteAll}. Returns its code.
	 */
	String enhancedService(Instant now) {
		return enhancedService(now, CLEANING_CATEGORY, "");
	}

	/**
	 * As {@link #enhancedService(Instant)}, in the category with this code: the seeded one, or a
	 * test category of that code created now and deleted by {@link #deleteAll}.
	 */
	String enhancedService(Instant now, String categoryCode) {
		return enhancedService(now, category(categoryCode, now), "-" + categoryCode);
	}

	private String enhancedService(Instant now, UUID categoryId, String suffix) {
		UUID id = UuidV7.next();
		String code = "test-care-" + this.batch.toLowerCase(java.util.Locale.ROOT) + suffix;
		this.jdbc.sql("""
				insert into services (id, market_id, category_id, risk_tier_id, code, sort_order, illustrative, active,
				    version, created_at, updated_at)
				values (:id, :market, :category, :tier, :code, 99, true, true, 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("category", categoryId)
			.param("tier", ENHANCED_TIER)
			.param("code", code)
			.param("now", Timestamp.from(now))
			.update();
		this.jdbc.sql("""
				insert into service_texts (service_id, language_code, name, description, needs_review)
				values (:id, 'en', 'Test care', 'A made-up test service.', false),
				    (:id, 'am', 'Test care', 'A made-up test service.', true)""")
			.param("id", id)
			.update();
		// The variant the staffing tests' orders name (StaffingTestData), removed with the service.
		this.jdbc.sql("""
				insert into service_variants (id, market_id, service_id, code, sort_order, active, version, created_at,
				    updated_at)
				values (:variant, :market, :id, 'deep', 1, true, 0, :now, :now)""")
			.param("variant", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("id", id)
			.param("now", Timestamp.from(now))
			.update();
		this.services.add(id);
		return code;
	}

	private UUID category(String code, Instant now) {
		java.util.Optional<UUID> seeded = this.jdbc
			.sql("select id from service_categories where market_id = :market and code = :code")
			.param("market", ETHIOPIA)
			.param("code", code)
			.query(UUID.class)
			.optional();
		if (seeded.isPresent()) {
			return seeded.get();
		}
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into service_categories (id, market_id, code, sort_order, illustrative, active, version,
				    created_at, updated_at)
				values (:id, :market, :code, 99, true, true, 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("code", code)
			.param("now", Timestamp.from(now))
			.update();
		this.jdbc.sql("""
				insert into service_category_texts (service_category_id, language_code, name, description, needs_review)
				values (:id, 'en', 'Test category', 'A made-up test category.', false),
				    (:id, 'am', 'Test category', 'A made-up test category.', true)""")
			.param("id", id)
			.update();
		this.categories.add(id);
		return id;
	}

	/** Records the enhanced tier's two extra checks as passed for these providers. */
	void passEnhancedChecks(List<UUID> providerIds, Instant now) {
		for (int start = 0; start < providerIds.size(); start += 1_000) {
			this.jdbc.sql("""
					insert into provider_stage_records (id, market_id, provider_id, stage, outcome, recorded_by_type,
					    recorded_at, version, created_at, updated_at)
					select gen_random_uuid(), :market, provider, stage, 'PASSED', 'SYSTEM', :now, 0, :now, :now
					from unnest(cast(:providers as uuid[])) as provider, unnest(cast(:stages as varchar(40)[])) as stage""")
				.param("market", ETHIOPIA)
				.param("providers", "{" + String.join(",", providerIds.subList(start, Math.min(start + 1_000,
						providerIds.size())).stream().map(UUID::toString).toList()) + "}")
				.param("stages", "{" + String.join(",", ENHANCED_CHECKS) + "}")
				.param("now", Timestamp.from(now))
				.update();
		}
	}

	/** Sets a provider's status directly (for example SUSPENDED), as the provider module would. */
	void status(UUID providerId, String status) {
		this.jdbc.sql("update providers set status = :status where id = :id")
			.param("status", status)
			.param("id", providerId)
			.update();
	}

	/**
	 * Places the provider's search point exactly {@code northMeters} north and {@code eastMeters}
	 * east of the pin (a test of rounding needs an exact distance; drawn points are random).
	 */
	void pointAt(UUID providerId, GeoPoint at) {
		this.jdbc.sql("""
				update provider_search_points set point = ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography
				where provider_id = :id""")
			.param("longitude", at.longitude())
			.param("latitude", at.latitude())
			.param("id", providerId)
			.update();
	}

	/** An offer ID whose holds {@link #deleteAll} removes. */
	UUID offer() {
		UUID id = UuidV7.next();
		this.offers.add(id);
		return id;
	}

	void track(UUID providerId) {
		this.providers.add(providerId);
	}

	/** Deletes every row created here and what assignment wrote for them (history and audit stay). */
	void deleteAll() {
		if (!this.requests.isEmpty()) {
			this.jdbc.sql("""
					delete from shared_timer where target_id in
					    (select id from candidate_request_targets where request_id in (:ids))""")
				.param("ids", this.requests)
				.update();
		}
		if (!this.offers.isEmpty()) {
			this.jdbc.sql("delete from shared_timer where target_id in (select id from provider_time_blocks where owner_id in (:ids))")
				.param("ids", this.offers)
				.update();
			this.jdbc.sql("delete from provider_time_blocks where owner_id in (:ids)").param("ids", this.offers).update();
		}
		if (!this.requests.isEmpty()) {
			this.jdbc.sql("delete from candidate_request_targets where request_id in (:ids)")
				.param("ids", this.requests)
				.update();
		}
		for (int start = 0; start < this.providers.size(); start += 1_000) {
			List<UUID> ids = this.providers.subList(start, Math.min(start + 1_000, this.providers.size()));
			this.jdbc.sql("delete from shared_timer where target_id in (select id from provider_time_blocks where provider_id in (:ids))")
				.param("ids", ids)
				.update();
			for (String table : List.of("provider_time_blocks", "provider_work_locks", "provider_search_point_redraws",
					"provider_search_points", "provider_zones", "provider_skills", "provider_category_activations",
					"provider_stage_records", "provider_weekly_slots", "provider_availability_exceptions",
					"provider_leave_requests", "provider_availabilities")) {
				this.jdbc.sql("delete from " + table + " where provider_id in (:ids)").param("ids", ids).update();
			}
			this.jdbc.sql("delete from providers where id in (:ids)").param("ids", ids).update();
		}
		this.jdbc.sql("delete from candidate_searches").update();
		if (!this.services.isEmpty()) {
			this.jdbc.sql("delete from services where id in (:ids)").param("ids", this.services).update();
		}
		if (!this.categories.isEmpty()) {
			this.jdbc.sql("delete from service_category_texts where service_category_id in (:ids)")
				.param("ids", this.categories)
				.update();
			this.jdbc.sql("delete from service_categories where id in (:ids)").param("ids", this.categories).update();
		}
		this.categories.clear();
		this.services.clear();
		this.providers.clear();
		this.requests.clear();
		this.offers.clear();
	}

}
