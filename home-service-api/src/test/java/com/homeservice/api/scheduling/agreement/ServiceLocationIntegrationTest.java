package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ADDIS_ABABA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ETHIOPIA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.PAYER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.VISIT_PRICE;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.within;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.scheduling.agreement.InvalidServiceLocationException.Reason;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;

/**
 * The service-location snapshot on the agreement (Plan P1.SL) against the real database, PostGIS
 * and the seeded Ethiopia market's address schema and illustrative coverage zones: stored and read
 * back exactly, immutable, unknown for an agreement without one, market-scoped, its zone kept in
 * the agreement's market, and usable by PostGIS as a geography.
 * <p>
 * Every address and pin here is fake: the pins are points inside the seeded illustrative zones,
 * and the text values say "Example".
 */
@IntegrationTest
class ServiceLocationIntegrationTest {

	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	/** The seeded illustrative Bole zone (markets): 38.770 to 38.830 east, 8.975 to 9.015 north. */
	static final UUID BOLE_ZONE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	/** The seeded illustrative Kirkos zone, which does not cover the Bole pin. */
	static final UUID KIRKOS_ZONE = UUID.fromString("01a2a7ec-220c-7a75-bcd7-7d9e226d490a");

	static final UUID ADDIS_ABABA_CITY = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final UUID BOLE_SUB_CITY = UUID.fromString("01a2a7ec-2203-7072-8f15-adc36221eb3e");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID KAMPALA_CITY = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");

	/** A fake pin inside the Bole zone, with more digits than any phone gives, to test precision. */
	static final double LATITUDE = 9.004123456789012;

	static final double LONGITUDE = 38.79123456789012;

	@Autowired
	AgreementService agreements;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	SchedulingFixtures fixtures;

	String policyKey;

	@Nullable UUID ugandaZone;

	@BeforeEach
	void setUp() {
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		// No policies: none is needed to make an agreement, and its location is all that is tested.
		this.policyKey = SchedulingFixtures.freshPolicyKey();
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		if (this.ugandaZone != null) {
			this.jdbc.sql("DELETE FROM coverage_zones WHERE id = :id").param("id", this.ugandaZone).update();
		}
		this.clock.useSystemTime();
	}

	/** A fake Addis Ababa address in the market's schema, given out of display order. */
	static Map<String, String> fakeAddress() {
		Map<String, String> address = new LinkedHashMap<>();
		address.put("landmark", "Example: behind the example building, blue gate");
		address.put("woreda", "Example 00");
		address.put("sub_city", BOLE_SUB_CITY.toString());
		address.put("city", ADDIS_ABABA_CITY.toString());
		address.put("location", LATITUDE + "," + LONGITUDE);
		address.put("floor", "Example 0");
		return address;
	}

	static NewAgreement oneTimeOrder(String policyKey, @Nullable NewServiceLocation location) {
		return oneTimeOrder(UuidV7.next(), policyKey, location);
	}

	static NewAgreement oneTimeOrder(UUID offerId, String policyKey, @Nullable NewServiceLocation location) {
		return new NewAgreement(offerId, 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER, null, policyKey, ADDIS_ABABA,
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null, location);
	}

	AgreementView create(NewAgreement agreement) {
		return this.fixtures
			.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(agreement, CUSTOMER, "customer-app")));
	}

	// --- Stored and read back ---

	@Test
	void theSnapshotIsStoredAndReadBackAsGivenInDisplayOrder() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		ServiceLocationView location = inEthiopia(() -> this.agreements.serviceLocation(agreement.id())).orElseThrow();

		assertThat(location.agreementId()).isEqualTo(agreement.id());
		assertThat(location.pin()).isEqualTo(new GeoPoint(LATITUDE, LONGITUDE));
		assertThat(location.coverageZoneId()).isEqualTo(BOLE_ZONE);
		assertThat(location.timeZone()).isEqualTo(ADDIS_ABABA).isEqualTo(agreement.timeZone());
		assertThat(location.takenAt()).isEqualTo(NOW);
		assertThat(location.address()).containsExactly(Map.entry("location", LATITUDE + "," + LONGITUDE),
				Map.entry("city", ADDIS_ABABA_CITY.toString()), Map.entry("sub_city", BOLE_SUB_CITY.toString()),
				Map.entry("woreda", "Example 00"),
				Map.entry("landmark", "Example: behind the example building, blue gate"),
				Map.entry("floor", "Example 0"));
		assertThat(inEthiopia(() -> this.agreements.serviceLocations(List.of(agreement.id()))))
			.containsExactly(Map.entry(agreement.id(), location));
	}

	@Test
	void thePinIsAPostgisGeographyThatKeepsEveryDigitAndMeasuresInMetres() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		Map<String, Object> stored = this.jdbc.sql("""
				SELECT service_latitude AS latitude, service_longitude AS longitude,
				       ST_Y(service_location::geometry) AS geography_latitude,
				       ST_X(service_location::geometry) AS geography_longitude,
				       ST_SRID(service_location::geometry) AS srid,
				       GeometryType(service_location::geometry) AS type,
				       ST_Distance(service_location,
				           ST_SetSRID(ST_MakePoint(:longitude, :latitude + 0.01), 4326)::geography) AS metres
				FROM agreements WHERE id = :id AND market_id = :market
				""")
			.param("id", agreement.id())
			.param("market", ETHIOPIA)
			.param("latitude", LATITUDE)
			.param("longitude", LONGITUDE)
			.query()
			.singleRow();

		assertThat(stored.get("latitude")).isEqualTo(LATITUDE);
		assertThat(stored.get("longitude")).isEqualTo(LONGITUDE);
		assertThat(stored.get("geography_latitude")).isEqualTo(LATITUDE);
		assertThat(stored.get("geography_longitude")).isEqualTo(LONGITUDE);
		assertThat(stored.get("srid")).isEqualTo(4326);
		assertThat(stored.get("type")).isEqualTo("POINT");
		// 0.01 degrees of latitude at 9 degrees north is about 1106 m on the WGS 84 ellipsoid.
		assertThat(((Number) stored.get("metres")).doubleValue()).isCloseTo(1106.0, within(1.0));
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id())).orElseThrow().pin())
			.isEqualTo(new GeoPoint(LATITUDE, LONGITUDE));
	}

	// --- Immutable ---

	@Test
	void acceptingTheSameOfferAgainWithTheSameLocationReturnsTheAgreementUnchanged() {
		UUID offerId = UuidV7.next();
		AgreementView first = create(oneTimeOrder(offerId, this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));
		this.clock.fixAt(NOW.plusSeconds(60));

		AgreementView again = create(oneTimeOrder(offerId, this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		assertThat(again.id()).isEqualTo(first.id());
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(first.id())).orElseThrow().takenAt()).isEqualTo(NOW);
	}

	@Test
	void theSnapshotCannotBeChangedByAcceptingTheOfferAgainWithAnotherAddress() {
		UUID offerId = UuidV7.next();
		AgreementView agreement = create(oneTimeOrder(offerId, this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));
		Map<String, String> moved = fakeAddress();
		moved.put("landmark", "Example: the other example building, red gate");

		assertThatExceptionOfType(OfferAlreadyAgreedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(
					oneTimeOrder(offerId, this.policyKey, new NewServiceLocation(moved, BOLE_ZONE)), CUSTOMER,
					"customer-app")))
			.withMessageContaining("service location")
			.withMessageNotContaining("Example");
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id())).orElseThrow().address())
			.containsEntry("landmark", "Example: behind the example building, blue gate");
	}

	@Test
	void anAgreementMadeWithoutALocationCannotGetOneLater() {
		UUID offerId = UuidV7.next();
		AgreementView agreement = create(oneTimeOrder(offerId, this.policyKey, null));

		assertThatExceptionOfType(OfferAlreadyAgreedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(
					oneTimeOrder(offerId, this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)), CUSTOMER,
					"customer-app")))
			.withMessageContaining("service location");
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id()))).isEmpty();
	}

	@Test
	void theDatabaseRefusesToChangeTheSnapshotButNotTheRestOfTheAgreement() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		for (String change : List.of("service_address = '{\"location\": \"9.0,38.8\"}'",
				"service_latitude = service_latitude + 0.001", "service_zone_id = '" + KIRKOS_ZONE + "'",
				"service_location_taken_at = service_location_taken_at + interval '1 second'",
				"service_latitude = NULL, service_longitude = NULL, service_zone_id = NULL, service_address = NULL, "
						+ "service_location_taken_at = NULL")) {
			assertRefusedByTheTrigger(change, agreement.id());
		}
		// Ordinary changes of the agreement (its status, rolling generation) still work.
		AgreementView active = inEthiopia(() -> this.agreements.transition(agreement.id(),
				AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		assertThat(active.status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id())).orElseThrow().pin())
			.isEqualTo(new GeoPoint(LATITUDE, LONGITUDE));
	}

	@Test
	void theDatabaseRefusesToAddASnapshotToAnAgreementMadeWithoutOneButNotItsOtherChanges() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, null));

		assertRefusedByTheTrigger("service_latitude = 9.0, service_longitude = 38.8, service_zone_id = '" + BOLE_ZONE
				+ "', service_address = '{\"location\": \"9.0,38.8\"}', service_location_taken_at = now()",
				agreement.id());
		AgreementView active = inEthiopia(() -> this.agreements.transition(agreement.id(),
				AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		assertThat(active.status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(agreement.id()))).isEmpty();
	}

	/** The trigger's own refusal: SQLSTATE 23001 (restrict_violation) with its message. */
	private void assertRefusedByTheTrigger(String change, UUID agreementId) {
		assertThatExceptionOfType(DataIntegrityViolationException.class).as(change)
			.isThrownBy(() -> this.jdbc.sql("UPDATE agreements SET " + change + " WHERE id = :id")
				.param("id", agreementId)
				.update())
			.satisfies(refused -> {
				assertThat(refused.getMostSpecificCause()).isInstanceOf(SQLException.class)
					.hasMessageContaining("the service-location snapshot never changes");
				assertThat(((SQLException) refused.getMostSpecificCause()).getSQLState()).isEqualTo("23001");
			});
	}

	// --- The database's checks on the columns ---

	@Test
	void theDatabaseRefusesAPartialSnapshot() {
		assertRefusedByConstraint("agreements_service_location_all_or_none",
				() -> insertRawAgreement("9.0", "38.8", "'" + BOLE_ZONE + "'", "NULL", "now()"));
		assertRefusedByConstraint("agreements_service_location_all_or_none",
				() -> insertRawAgreement("9.0", "38.8", "NULL", "'{\"location\": \"9.0,38.8\"}'", "now()"));
	}

	@Test
	void theDatabaseRefusesAnAddressThatIsNotAJsonObject() {
		assertRefusedByConstraint("agreements_service_address_check",
				() -> insertRawAgreement("9.0", "38.8", "'" + BOLE_ZONE + "'", "'[]'", "now()"));
	}

	@Test
	void theDatabaseRefusesAPinOutOfRange() {
		assertRefusedByConstraint("agreements_service_latitude_check",
				() -> insertRawAgreement("91", "38.8", "'" + BOLE_ZONE + "'", "'{}'", "now()"));
		assertRefusedByConstraint("agreements_service_longitude_check",
				() -> insertRawAgreement("9.0", "181", "'" + BOLE_ZONE + "'", "'{}'", "now()"));
	}

	private static void assertRefusedByConstraint(String constraint, Runnable insert) {
		assertThatExceptionOfType(DataIntegrityViolationException.class).as(constraint)
			.isThrownBy(insert::run)
			.withMessageContaining("\"" + constraint + "\"");
	}

	// --- Unknown for an agreement without one ---

	@Test
	void anAgreementWithoutASnapshotHasAnUnknownServiceLocation() {
		AgreementView without = create(oneTimeOrder(this.policyKey, null));
		AgreementView with = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		assertThat(inEthiopia(() -> this.agreements.serviceLocation(without.id()))).isEmpty();
		assertThat(inEthiopia(() -> this.agreements.serviceLocations(List.of(without.id(), with.id()))))
			.containsOnlyKeys(with.id());
		assertThat(this.jdbc.sql("""
				SELECT count(*) FROM agreements
				WHERE id = :id AND service_location IS NULL AND service_address IS NULL AND service_zone_id IS NULL
				""").param("id", without.id()).query(Long.class).single()).isOne();
	}

	@Test
	void anUnknownAgreementIsNotFound() {
		UUID unknown = UuidV7.next();

		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.serviceLocation(unknown)));
		assertThat(inEthiopia(() -> this.agreements.serviceLocations(List.of(unknown)))).isEmpty();
	}

	// --- Market scoping ---

	@Test
	void anotherMarketNeitherSeesTheSnapshotNorTheAgreement() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		assertThatExceptionOfType(AgreementNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.agreements.serviceLocation(agreement.id())));
		assertThat(MarketScope.call(UGANDA, () -> this.agreements.serviceLocations(List.of(agreement.id())))).isEmpty();
	}

	@Test
	void readingTheSnapshotNeedsAMarketScope() {
		AgreementView agreement = create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), BOLE_ZONE)));

		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.serviceLocation(agreement.id()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.agreements.serviceLocations(List.of(agreement.id())));
	}

	// --- The zone stays within the market and covers the pin ---

	@Test
	void aZoneOfTheMarketThatDoesNotCoverThePinIsRefusedAndNoAgreementIsMade() {
		NewAgreement order = oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), KIRKOS_ZONE));

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> create(order))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.ZONE_DOES_NOT_COVER_PIN);
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	@Test
	void aZoneOfAnotherMarketIsRefusedByTheServiceAndByTheDatabase() {
		UUID ugandaZone = insertUgandaZoneAround(LATITUDE, LONGITUDE);

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> create(oneTimeOrder(this.policyKey, new NewServiceLocation(fakeAddress(), ugandaZone))))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.ZONE_DOES_NOT_COVER_PIN);

		// The composite foreign key: a row of Ethiopia may name a zone of Ethiopia, never of Uganda.
		UUID allowed = insertRawAgreement(BOLE_ZONE);
		this.jdbc.sql("DELETE FROM agreements WHERE id = :id").param("id", allowed).update();
		assertRefusedByConstraint("agreements_service_zone_same_market", () -> insertRawAgreement(ugandaZone));
	}

	@Test
	void aZoneOfAnotherCityThanTheAddresssIsRefusedAndNoAgreementIsMade() {
		Map<String, String> address = fakeAddress();
		address.put("city", UuidV7.next().toString());
		NewAgreement order = oneTimeOrder(this.policyKey, new NewServiceLocation(address, BOLE_ZONE));

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> create(order))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.ZONE_NOT_IN_CITY);
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	@Test
	void anAgreementInAnotherTimeZoneThanItsCitysIsRefusedAndNoAgreementIsMade() {
		NewAgreement order = new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER, null,
				this.policyKey, ZoneId.of("Africa/Nairobi"),
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 5), LocalTime.of(9, 0), Duration.ofHours(4)),
				VISIT_PRICE, null, new NewServiceLocation(fakeAddress(), BOLE_ZONE));

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> create(order))
			.extracting(InvalidServiceLocationException::reason)
			.isEqualTo(Reason.TIME_ZONE_NOT_CITYS);
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	@Test
	void anAddressThatDoesNotFitTheMarketsSchemaIsRefusedAndNoAgreementIsMade() {
		Map<String, String> address = fakeAddress();
		address.remove("landmark");
		address.put("postcode", "00000");
		NewAgreement order = oneTimeOrder(this.policyKey, new NewServiceLocation(address, BOLE_ZONE));

		assertThatExceptionOfType(InvalidServiceLocationException.class)
			.isThrownBy(() -> create(order))
			.satisfies(refused -> {
				assertThat(refused.reason()).isEqualTo(Reason.ADDRESS_DOES_NOT_FIT_SCHEMA);
				assertThat(refused.violations()).extracting(violation -> violation.fieldKey())
					.containsExactly("landmark", "postcode");
			});
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(order.offerId()))).isEmpty();
	}

	/** An illustrative test zone of Uganda (Kampala) around the pin; deleted after the test. */
	private UUID insertUgandaZoneAround(double latitude, double longitude) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				INSERT INTO coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
				                            created_at, updated_at)
				VALUES (:id, :market, :city, :name,
				        ST_Multi(ST_Expand(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326), 0.01)),
				        true, true, 0, now(), now())
				""")
			.param("id", id)
			.param("market", UGANDA)
			.param("city", KAMPALA_CITY)
			.param("name", "P1.SL test zone " + id)
			.param("latitude", latitude)
			.param("longitude", longitude)
			.update();
		this.ugandaZone = id;
		return id;
	}

	/** An Ethiopia agreement row written directly, with a valid snapshot naming {@code zoneId}. */
	private UUID insertRawAgreement(UUID zoneId) {
		return insertRawAgreement(Double.toString(LATITUDE), Double.toString(LONGITUDE), "'" + zoneId + "'",
				"'{\"location\": \"9.0,38.8\"}'", "now()");
	}

	/**
	 * An Ethiopia agreement row written directly, with the snapshot columns given as SQL
	 * expressions (fixed test values only). The caller deletes a row that is accepted.
	 */
	private UUID insertRawAgreement(String latitude, String longitude, String zone, String address, String takenAt) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				INSERT INTO agreements (id, market_id, reference, kind, status, offer_id, offer_version,
				    payer_customer_id, recipient_customer_id, policy_key, time_zone, holiday_rule,
				    agreed_price_amount, agreed_price_currency, generation_number, version, created_at, updated_at,
				    service_latitude, service_longitude, service_zone_id, service_address, service_location_taken_at)
				VALUES (:id, :market, :reference, 'ONE_TIME_ORDER', 'AWAITING_PAYMENT', :offer, 1, :payer, :payer,
				    :policyKey, 'Africa/Addis_Ababa', 'KEEP', 1250.00, 'ETB', 0, 0, now(), now(),
				    %s, %s, %s, %s, %s)
				""".formatted(latitude, longitude, zone, address, takenAt))
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("reference", "TS-" + id.toString().substring(24))
			.param("offer", UuidV7.next())
			.param("payer", PAYER)
			.param("policyKey", this.policyKey)
			.update();
		return id;
	}

}
