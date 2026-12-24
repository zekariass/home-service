package com.homeservice.api.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.reference.ReferenceCode;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.time.TestClock;

/**
 * The shared persistence conventions on a test-only market-scoped entity: Money columns, UUIDv7
 * IDs, Clock-driven timestamps, optimistic locking and per-market reference codes. Market scoping
 * itself is proven on the markets module's cities ({@code CityScopingIntegrationTest}).
 */
@IntegrationTest
class MarketScopedEntityIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final ReferenceCodeFormat TEST_REFERENCE = ReferenceCodeFormat.withPrefix("TS");

	@Autowired
	PricedTestItemRepository items;

	@Autowired
	ReferenceCodeGenerator references;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	TestClock clock;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void cleanUp() {
		clock.useSystemTime();
		jdbc.sql("delete from test_priced_items").update();
	}

	@Test
	void moneyIsStoredAsAmountAndCurrencyColumnsAndLoadsEqual() {
		PricedTestItem etb = save(ETHIOPIA, "TS-0000-0000", Money.of("1250.50", "ETB"));
		PricedTestItem ugx = save(UGANDA, "TS-0000-0000", Money.of("85000", "UGX"));

		Map<String, Object> row = jdbc.sql("select price_amount, price_currency from test_priced_items where id = ?")
			.param(etb.getId())
			.query()
			.singleRow();
		assertThat(row.get("price_amount")).isEqualTo(new BigDecimal("1250.5000"));
		assertThat(row.get("price_currency")).isEqualTo("ETB");

		Money loadedEtb = MarketScope.call(ETHIOPIA, () -> items.findById(etb.getId()).orElseThrow().getPrice());
		Money loadedUgx = MarketScope.call(UGANDA, () -> items.findById(ugx.getId()).orElseThrow().getPrice());
		assertThat(loadedEtb).isEqualTo(Money.of("1250.50", "ETB"));
		assertThat(loadedEtb.amount()).isEqualByComparingTo("1250.5").hasScaleOf(1);
		assertThat(loadedUgx).isEqualTo(Money.of("85000", "UGX"));
		assertThat(loadedUgx.amount()).hasScaleOf(0);
	}

	@Test
	void anAmountFinerThanTheCurrencysExponentNeverReachesTheColumn() {
		assertThatThrownBy(() -> save(ETHIOPIA, "TS-0000-0000", Money.of("14.9985", "ETB")))
			.isInstanceOf(ArithmeticException.class);
		assertThatThrownBy(() -> save(UGANDA, "TS-0000-0000", Money.of("85000.5", "UGX")))
			.isInstanceOf(ArithmeticException.class);

		assertThat(jdbc.sql("select count(*) from test_priced_items").query(Integer.class).single()).isZero();
	}

	@Test
	void anAmountTheColumnWouldRoundIsRejectedInsteadOfStored() {
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> items.save(PricedTestItem.withUncheckedPrice("TS-0000-0000", Money.of("10.12345", "ETB")))))
			.rootCause()
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("more than 4 decimal places");

		assertThat(jdbc.sql("select count(*) from test_priced_items").query(Integer.class).single()).isZero();
	}

	@Test
	void entityIdsAreUuidV7InInsertOrder() {
		List<UUID> inserted = new ArrayList<>();
		for (int i = 0; i < 50; i++) {
			inserted.add(save(ETHIOPIA, "TS-%04d-0000".formatted(i), Money.of("1", "ETB")).getId());
		}

		assertThat(inserted).allSatisfy(id -> assertThat(UuidV7.isVersion7(id)).isTrue());
		List<UUID> databaseOrder = jdbc.sql("select id from test_priced_items order by id").query(UUID.class).list();
		assertThat(databaseOrder).containsExactlyElementsOf(inserted);
	}

	@Test
	void timestampsComeFromTheApplicationClockAndEachUpdateBumpsTheVersion() {
		Instant created = Instant.parse("2027-01-15T07:30:00Z");
		clock.fixAt(created);
		UUID id = save(ETHIOPIA, "TS-0000-0000", Money.of("100.00", "ETB")).getId();

		clock.advance(Duration.ofMinutes(5));
		MarketScope.run(ETHIOPIA, () -> transaction
			.executeWithoutResult(status -> items.findById(id).orElseThrow().reprice(Money.of("120.00", "ETB"), currencies.require("ETB"))));

		PricedTestItem item = MarketScope.call(ETHIOPIA, () -> items.findById(id).orElseThrow());
		assertThat(item.getCreatedAt()).isEqualTo(created);
		assertThat(item.getUpdatedAt()).isEqualTo(created.plus(Duration.ofMinutes(5)));
		assertThat(item.getVersion()).isEqualTo(1);
		assertThat(item.getPrice()).isEqualTo(Money.of("120", "ETB"));
	}

	@Test
	void aStaleUpdateIsRejectedByTheVersionColumn() {
		UUID id = save(ETHIOPIA, "TS-0000-0000", Money.of("100.00", "ETB")).getId();
		PricedTestItem first = MarketScope.call(ETHIOPIA, () -> items.findById(id).orElseThrow());
		PricedTestItem second = MarketScope.call(ETHIOPIA, () -> items.findById(id).orElseThrow());

		first.reprice(Money.of("110.00", "ETB"), currencies.require("ETB"));
		MarketScope.run(ETHIOPIA, () -> items.save(first));
		second.reprice(Money.of("90.00", "ETB"), currencies.require("ETB"));

		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> items.save(second)))
			.isInstanceOf(OptimisticLockingFailureException.class);
		assertThat(MarketScope.call(ETHIOPIA, () -> items.findById(id).orElseThrow().getPrice()))
			.isEqualTo(Money.of("110.00", "ETB"));
	}

	@Test
	void aReferenceIsUniqueWithinAMarketButMayRepeatInAnother() {
		save(ETHIOPIA, "TS-7K3M-9QX0", Money.of("1", "ETB"));
		save(UGANDA, "TS-7K3M-9QX0", Money.of("1", "UGX"));

		assertThatThrownBy(() -> save(ETHIOPIA, "TS-7K3M-9QX0", Money.of("2", "ETB")))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void allocatedReferencesAreCheckedAgainstTheCurrentMarketOnly() {
		ReferenceCode taken = MarketScope.call(ETHIOPIA,
				() -> references.next(TEST_REFERENCE, code -> items.existsByReference(code.value())));
		save(ETHIOPIA, taken.value(), Money.of("1", "ETB"));

		assertThat(MarketScope.call(ETHIOPIA, () -> items.existsByReference(taken.value()))).isTrue();
		assertThat(MarketScope.call(UGANDA, () -> items.existsByReference(taken.value()))).isFalse();
	}

	private PricedTestItem save(UUID market, String reference, Money price) {
		CurrencyDefinition currency = currencies.require(price.currency());
		return MarketScope.call(market, () -> items.save(new PricedTestItem(reference, "Fixture item", price, currency)));
	}

}
