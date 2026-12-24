package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PricingFixtures.inEthiopia;
import static com.homeservice.api.pricing.PricingFixtures.inUganda;
import static com.homeservice.api.pricing.PricingFixtures.priceBook;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Immutable price snapshots (Plan P0.23: "a snapshot reproduces exactly from its stored
 * versions"): what a snapshot records, that it calculates again to the same price after a new
 * price book version is published, and that the database refuses to change it. Snapshots are
 * kept for good, so nothing is deleted. Prices are illustrative.
 */
@IntegrationTest
class PriceSnapshotIntegrationTest {

	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	@Autowired
	PricingService pricing;

	@Autowired
	PricingAdministration administration;

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactions;

	@Autowired
	TestClock clock;

	PricingFixtures fixtures;

	@BeforeEach
	void freshServiceAndFixedTime() {
		this.clock.fixAt(START);
		this.fixtures = new PricingFixtures(this.catalogue, this.forms, this.jdbc).createServiceWithForm();
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteService();
		this.clock.useSystemTime();
	}

	String service() {
		return this.fixtures.serviceCode;
	}

	PriceBookVersionView publish(String content) {
		return PricingFixtures.publish(this.administration, service(), content);
	}

	PriceSnapshotView snapshot(PriceCondition... conditions) {
		AnsweredForm answers = this.fixtures.answers();
		return inEthiopia(() -> this.pricing.createSnapshot(new PriceRequest("regular", answers, Set.of(conditions))));
	}

	// --- Done when: a snapshot reproduces exactly from its stored versions ---

	@Test
	void aSnapshotReproducesExactlyFromItsStoredVersionsAfterANewVersionIsPublished() {
		PriceBookVersionView v1 = publish(priceBook());
		PriceSnapshotView snapshot = snapshot(PriceCondition.PUBLIC_HOLIDAY);

		// Version 2 raises the visit.
		this.clock.advance(Duration.ofMinutes(1));
		PriceBookVersionView v2 = publish(priceBook("400.00", "1529.50"));

		PriceQuote reproduced = inEthiopia(() -> this.pricing.reproduce(snapshot.id()));
		PriceSnapshotView stored = inEthiopia(() -> this.pricing.getSnapshot(snapshot.id()));
		PriceQuote now = inEthiopia(() -> this.pricing.quote(
				new PriceRequest("regular", this.fixtures.answers(), Set.of(PriceCondition.PUBLIC_HOLIDAY))));

		assertThat(reproduced).isEqualTo(snapshot.quote());
		assertThat(stored).isEqualTo(snapshot);
		assertThat(snapshot.quote().priceBook()).isEqualTo(v1.version());
		// 300 + 450 + 360 + 120 = 1230; holiday 25% = 307.50; 1537.50 rounds to 1538; VAT 230.70.
		assertThat(snapshot.quote().total()).isEqualTo(Money.of("1768.70", "ETB"));
		assertThat(now.priceBook()).isEqualTo(v2.version());
		assertThat(now.total()).isNotEqualTo(snapshot.quote().total());
	}

	@Test
	void aSnapshotRecordsEverythingItWasCalculatedFrom() {
		PriceBookVersionView published = publish(priceBook());
		AnsweredForm answers = this.fixtures.answers();

		PriceSnapshotView snapshot = snapshot(PriceCondition.SAME_DAY, PriceCondition.PUBLIC_HOLIDAY);

		assertThat(snapshot.quote().priceBook().ref()).isEqualTo(published.ref());
		assertThat(snapshot.quote().priceBook().contentHash()).isEqualTo(published.contentHash());
		assertThat(snapshot.formVersion()).isEqualTo(answers.formVersion());
		assertThat(snapshot.formVersionId()).isEqualTo(answers.formVersionId());
		// Only the dimensions the price book declares, with the answers' values.
		assertThat(answers.dimensions().values()).containsKeys("property_type", "bathrooms", "duration");
		assertThat(snapshot.dimensions().values()).containsOnlyKeys("bedrooms", "extras", "has_pets", "hours")
			.allSatisfy((key, value) -> assertThat(value).isEqualTo(answers.dimensions().values().get(key)));
		assertThat(snapshot.conditions()).containsExactlyInAnyOrder(PriceCondition.SAME_DAY,
				PriceCondition.PUBLIC_HOLIDAY);
		assertThat(snapshot.pricedAt()).isEqualTo(START);
		assertThat(snapshot.quote().rounding()).isEqualTo(new PriceRounding(BigDecimal.ONE,
				RoundingMode.HALF_UP, RoundingMode.HALF_UP));
		assertThat(snapshot.quote().lines()).extracting(PriceLine::rule, PriceLine::quantity, PriceLine::unitAmount,
				PriceLine::percent, PriceLine::amount)
			.containsExactly(tuple("visit", null, null, null, Money.of("300.00", "ETB")),
					tuple("laundry", null, null, null, Money.of("120.00", "ETB")),
					tuple("bedrooms", 3L, Money.of("150.00", "ETB"), null, Money.of("450.00", "ETB")),
					tuple("hours", 4L, Money.of("90.00", "ETB"), null, Money.of("360.00", "ETB")),
					tuple("holiday", null, null, new BigDecimal("25"), Money.of("307.50", "ETB")),
					tuple("rounding", null, null, null, Money.of("0.50", "ETB")),
					tuple("vat", null, null, new BigDecimal("15"), Money.of("230.70", "ETB")));
		assertThat(snapshot.quote().lines().get(0).labels()).containsEntry("en", "Illustrative visit");
	}

	@Test
	void dimensionsThatAreNotTheFormsAreRefused() {
		publish(priceBook());
		AnsweredForm answers = this.fixtures.answers();
		AnsweredForm tampered = new AnsweredForm(answers.serviceCode(), answers.formVersion(), answers.formVersionId(),
				answers.answers(), new PricingDimensions(Map.of("bedrooms", new DimensionValue.Count(1))));

		assertThatExceptionOfType(InvalidPriceInputException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.createSnapshot(new PriceRequest("regular", tampered,
					Set.of()))));
	}

	/**
	 * A form version that no longer gives a dimension the price book reads: pricing refuses rather
	 * than leave the per-bedroom charge silently out of the price.
	 */
	@Test
	void aPriceBookThatDoesNotFitTheAnswersFormVersionIsRefused() {
		publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		this.fixtures.publishForm(PricingFixtures.formWithRoomsNotBedrooms());
		AnsweredForm toVersion2 = this.fixtures.answers(2);
		PriceRequest request = new PriceRequest("regular", toVersion2, Set.of());

		assertThat(toVersion2.dimensions().values()).containsKey("rooms").doesNotContainKey("bedrooms");
		assertThatExceptionOfType(PriceBookFormMismatchException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.quote(request)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/dimensions/bedrooms: form catalogue.form/" + service() + "/2 has no such dimension"));
		assertThatExceptionOfType(PriceBookFormMismatchException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.createSnapshot(request)));
		// Answers to version 1, now superseded, are still priced (open question Q12).
		assertThat(inEthiopia(() -> this.pricing.quote(new PriceRequest("regular", this.fixtures.answers(1), Set.of())))
			.total()).isEqualTo(Money.of("1414.50", "ETB"));
	}

	/** Open question Q11: a sensitive answer the price book does not read is never stored. */
	@Test
	void aDimensionThePriceBookDoesNotReadIsNotStored() {
		publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		this.fixtures.publishForm(PricingFixtures.formWithChildOrElderlyHouseholdSize());
		AnsweredForm answers = this.fixtures.answers(2, PricingFixtures.ANSWERS_WITH_HOUSEHOLD);

		PriceSnapshotView snapshot = inEthiopia(
				() -> this.pricing.createSnapshot(new PriceRequest("regular", answers, Set.of())));

		assertThat(answers.dimensions().values()).containsEntry("people", new DimensionValue.Count(3));
		assertThat(snapshot.dimensions().values()).doesNotContainKey("people");
		assertThat(this.jdbc.sql("select dimensions from price_snapshots where id = ?")
			.param(snapshot.id())
			.query(String.class)
			.single()).doesNotContain("people").contains("bedrooms");
		assertThat(inEthiopia(() -> this.pricing.reproduce(snapshot.id()))).isEqualTo(snapshot.quote());
	}

	/** Open question Q11: a form version that marks a dimension the book reads as sensitive. */
	@Test
	void aPriceBookReadingADimensionTheAnswersFormMarksSensitiveIsRefused() {
		publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		this.fixtures.publishForm(PricingFixtures.formWithSensitiveBedrooms());
		PriceRequest request = new PriceRequest("regular", this.fixtures.answers(2), Set.of());

		assertThatExceptionOfType(PriceBookFormMismatchException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.quote(request)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/dimensions/bedrooms: form catalogue.form/"
					+ service() + "/2 sets it from question 'bedrooms', which is marked sensitive; a price may not "
					+ "depend on it"));
		assertThatExceptionOfType(PriceBookFormMismatchException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.createSnapshot(request)));
	}

	@Test
	void aServiceWithoutAPublishedPriceBookHasNoPrice() {
		AnsweredForm answers = this.fixtures.answers();

		assertThatExceptionOfType(PriceBookNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricing.quote(new PriceRequest("regular", answers, Set.of()))));
	}

	@Test
	void aSnapshotIsVisibleOnlyInItsMarket() {
		publish(priceBook());
		PriceSnapshotView snapshot = snapshot();

		assertThatExceptionOfType(PriceSnapshotNotFoundException.class)
			.isThrownBy(() -> inUganda(() -> this.pricing.getSnapshot(snapshot.id())));
	}

	// --- The database keeps snapshots immutable ---

	@Test
	void theDatabaseRefusesToChangeOrDeleteASnapshotOrItsLines() {
		publish(priceBook());
		UUID id = snapshot().id();

		assertThatThrownBy(() -> this.jdbc.sql("update price_snapshots set total_amount = 0 where id = ?")
			.param(id)
			.update()).isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
		assertThatThrownBy(() -> this.jdbc.sql("delete from price_snapshot_lines where snapshot_id = ?")
			.param(id)
			.update()).isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
		assertThatThrownBy(() -> this.jdbc.sql("delete from price_snapshots where id = ?").param(id).update())
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("immutable");
		assertThat(inEthiopia(() -> this.pricing.reproduce(id)))
			.isEqualTo(inEthiopia(() -> this.pricing.getSnapshot(id)).quote());
	}

	@Test
	void theDatabaseRefusesALineAddedToAnOldSnapshot() {
		publish(priceBook());
		UUID id = snapshot().id();

		assertThatThrownBy(() -> this.jdbc.sql("""
				insert into price_snapshot_lines (snapshot_id, line_index, rule_code, rule_type, labels, line_amount,
				    line_currency, informational)
				values (?, 99, 'extra', 'BASE', '{}', 0, 'ETB', false)""").param(id).update())
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("can only be written with the snapshot");
	}

	@Test
	void theDatabaseRefusesASnapshotWhoseTotalIsNotTheSumOfItsLines() {
		publish(priceBook());
		UUID existing = snapshot().id();
		UUID copy = UuidV7.next();

		assertThatThrownBy(() -> new TransactionTemplate(this.transactions).executeWithoutResult(status -> {
			this.jdbc.sql("""
					insert into price_snapshots (id, market_id, service_code, variant_code, price_book_version_id,
					    price_book_key, price_book_number, price_book_hash, form_version_id, form_key, form_number,
					    dimensions, conditions, total_amount, total_currency, rounding_increment, rounding_mode,
					    line_rounding_mode, priced_at, version, created_at, updated_at)
					select ?, market_id, service_code, variant_code, price_book_version_id, price_book_key,
					    price_book_number, price_book_hash, form_version_id, form_key, form_number, dimensions,
					    conditions, total_amount + 1, total_currency, rounding_increment, rounding_mode,
					    line_rounding_mode, priced_at, 0, created_at, updated_at
					from price_snapshots where id = ?""").params(copy, existing).update();
			this.jdbc.sql("""
					insert into price_snapshot_lines (snapshot_id, line_index, rule_code, rule_type, labels,
					    quantity, unit_amount, unit_currency, percent, line_amount, line_currency, informational)
					select ?, line_index, rule_code, rule_type, labels, quantity, unit_amount, unit_currency, percent,
					    line_amount, line_currency, informational
					from price_snapshot_lines where snapshot_id = ?""").params(copy, existing).update();
		})).isInstanceOf(DataAccessException.class).hasMessageContaining("is not the sum of its lines");
	}

	/** Checking a snapshot early does not let a line be added after the check. */
	@Test
	void theDatabaseChecksALineAddedAfterAnEarlyCheck() {
		publish(priceBook());
		UUID existing = snapshot().id();
		UUID copy = UuidV7.next();

		assertThatThrownBy(() -> new TransactionTemplate(this.transactions).executeWithoutResult(status -> {
			this.jdbc.sql("""
					insert into price_snapshots (id, market_id, service_code, variant_code, price_book_version_id,
					    price_book_key, price_book_number, price_book_hash, form_version_id, form_key, form_number,
					    dimensions, conditions, total_amount, total_currency, rounding_increment, rounding_mode,
					    line_rounding_mode, priced_at, version, created_at, updated_at)
					select ?, market_id, service_code, variant_code, price_book_version_id, price_book_key,
					    price_book_number, price_book_hash, form_version_id, form_key, form_number, dimensions,
					    conditions, total_amount, total_currency, rounding_increment, rounding_mode,
					    line_rounding_mode, priced_at, 0, created_at, updated_at
					from price_snapshots where id = ?""").params(copy, existing).update();
			this.jdbc.sql("""
					insert into price_snapshot_lines (snapshot_id, line_index, rule_code, rule_type, labels,
					    quantity, unit_amount, unit_currency, percent, line_amount, line_currency, informational)
					select ?, line_index, rule_code, rule_type, labels, quantity, unit_amount, unit_currency, percent,
					    line_amount, line_currency, informational
					from price_snapshot_lines where snapshot_id = ?""").params(copy, existing).update();
			// The copy balances, so checking it now passes ...
			this.jdbc.sql("set constraints price_snapshots_lines_balance immediate").update();
			// ... and a line added afterwards is checked at commit.
			this.jdbc.sql("""
					insert into price_snapshot_lines (snapshot_id, line_index, rule_code, rule_type, labels, line_amount,
					    line_currency, informational)
					select ?, count(*), 'extra', 'BASE', '{}', 100, 'ETB', false
					from price_snapshot_lines where snapshot_id = ?""").params(copy, existing).update();
		})).isInstanceOf(DataAccessException.class).hasMessageContaining("is not the sum of its lines");
	}

	@Test
	void theDatabaseRefusesASnapshotWithAHashThatIsNotItsVersions() {
		publish(priceBook());
		UUID existing = snapshot().id();

		assertThatThrownBy(() -> this.jdbc.sql("""
				insert into price_snapshots (id, market_id, service_code, variant_code, price_book_version_id,
				    price_book_key, price_book_number, price_book_hash, form_version_id, form_key, form_number,
				    dimensions, conditions, total_amount, total_currency, rounding_increment, rounding_mode,
				    line_rounding_mode, priced_at, version, created_at, updated_at)
				select ?, market_id, service_code, variant_code, price_book_version_id, price_book_key,
				    price_book_number, repeat('0', 64), form_version_id, form_key, form_number, dimensions,
				    conditions, total_amount, total_currency, rounding_increment, rounding_mode,
				    line_rounding_mode, priced_at, 0, created_at, updated_at
				from price_snapshots where id = ?""").params(UuidV7.next(), existing).update())
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("is not a published version of price book");
	}

}
