package com.homeservice.api.markets.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/**
 * Proves market scoping (Design §15.9) on the markets module's market-scoped entity, cities:
 * through JPA a query cannot return another market's rows, an insert gets the current market or
 * is rejected without one, and another market's rows cannot be changed. Also records the known
 * gap: plain JDBC (and jOOQ) is not scoped.
 */
@IntegrationTest
class CityScopingIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final UUID KAMPALA = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");

	static final ZoneId ADDIS_ABABA_TIME = ZoneId.of("Africa/Addis_Ababa");

	@Autowired
	CityRepository cities;

	@Autowired
	MarketRepository markets;

	@Autowired
	EntityManager entityManager;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void restoreSeedData() {
		jdbc.sql("delete from cities where id not in (?, ?)").param(ADDIS_ABABA).param(KAMPALA).update();
		jdbc.sql("update cities set active = true, name = 'Addis Ababa' where id = ?").param(ADDIS_ABABA).update();
		jdbc.sql("update cities set active = true, name = 'Kampala' where id = ?").param(KAMPALA).update();
	}

	@Test
	void repositoryQueriesReturnOnlyTheCurrentMarketsRows() {
		assertThat(MarketScope.call(ETHIOPIA, () -> cities.findAll())).extracting(CityEntity::getName)
			.containsExactly("Addis Ababa");
		assertThat(MarketScope.call(UGANDA, () -> cities.findAll())).extracting(CityEntity::getName)
			.containsExactly("Kampala");
		assertThat(MarketScope.call(ETHIOPIA, () -> cities.findByActiveTrueOrderByName())).extracting(CityEntity::getId)
			.containsExactly(ADDIS_ABABA);
		assertThat(MarketScope.call(ETHIOPIA, () -> cities.count())).isEqualTo(1);
	}

	@Test
	void anotherMarketsRowCannotBeLoadedEvenByItsId() {
		MarketScope.run(ETHIOPIA, () -> {
			assertThat(cities.findById(KAMPALA)).isEmpty();
			assertThat(cities.existsById(KAMPALA)).isFalse();
			transaction.executeWithoutResult(status -> {
				assertThat(entityManager.find(CityEntity.class, KAMPALA)).isNull();
				assertThat(entityManager.createQuery("select c from CityEntity c where c.id = :id", CityEntity.class)
					.setParameter("id", KAMPALA)
					.getResultList()).isEmpty();
			});
		});
	}

	@Test
	void withoutACurrentMarketScopedQueriesReturnNothingButPlatformDataIsReadable() {
		assertThat(cities.findAll()).isEmpty();
		assertThat(cities.findById(ADDIS_ABABA)).isEmpty();
		// Markets created by the market set-up tests stay (their history and audit entries refer to them).
		assertThat(markets.findAll()).extracting(MarketEntity::getCode).contains("ET", "UG");
	}

	@Test
	void anInsertGetsTheCurrentMarket() {
		CityEntity saved = MarketScope.call(UGANDA,
				() -> cities.save(new CityEntity("Entebbe (test)", ZoneId.of("Africa/Kampala"), true)));

		assertThat(saved.getMarketId()).isEqualTo(UGANDA);
		assertThat(jdbc.sql("select market_id from cities where id = ?").param(saved.getId()).query(UUID.class).single())
			.isEqualTo(UGANDA);
		assertThat(MarketScope.call(ETHIOPIA, () -> cities.findById(saved.getId()))).isEmpty();
	}

	@Test
	void anInsertWithoutACurrentMarketIsRejected() {
		assertThatThrownBy(() -> cities.save(new CityEntity("Nowhere (test)", ADDIS_ABABA_TIME, true)))
			.hasRootCauseInstanceOf(MarketScopeRequiredException.class);

		assertThat(jdbc.sql("select count(*) from cities").query(Integer.class).single()).isEqualTo(2);
	}

	@Test
	void bulkUpdatesTouchOnlyTheCurrentMarketsRows() {
		int updated = MarketScope.call(ETHIOPIA, () -> transaction.execute(
				status -> entityManager.createQuery("update CityEntity c set c.active = false").executeUpdate()));

		assertThat(updated).isEqualTo(1);
		assertThat(jdbc.sql("select active from cities where id = ?").param(KAMPALA).query(Boolean.class).single())
			.isTrue();
		assertThat(jdbc.sql("select active from cities where id = ?").param(ADDIS_ABABA).query(Boolean.class).single())
			.isFalse();
	}

	@Test
	void anotherMarketsDetachedRowCannotBeSavedFromThisMarket() {
		CityEntity kampala = MarketScope.call(UGANDA, () -> cities.findById(KAMPALA).orElseThrow());
		kampala.rename("Renamed from Ethiopia (test)");

		// From Ethiopia's scope the row does not exist, so the versioned merge fails as if it had been deleted.
		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> cities.save(kampala)))
			.isInstanceOf(OptimisticLockingFailureException.class);

		assertThat(jdbc.sql("select name from cities where id = ?").param(KAMPALA).query(String.class).single())
			.isEqualTo("Kampala");
	}

	@Test
	void aMarketScopeCannotBeSwitchedInsideATransaction() {
		MarketScope.run(ETHIOPIA, () -> transaction.executeWithoutResult(status -> {
			assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> cities.findAll())).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("enter the market scope before the transaction starts");
			assertThat(MarketScope.call(ETHIOPIA, () -> cities.findAll())).hasSize(1);
		}));
		transaction.executeWithoutResult(status -> assertThatThrownBy(() -> MarketScope.call(ETHIOPIA, () -> cities.findAll()))
			.isInstanceOf(IllegalStateException.class));
	}

	/**
	 * Documents the caveat in AGENTS.md: SQL that bypasses Hibernate (JDBC, jOOQ, native queries)
	 * is not scoped, and must filter on the current market itself.
	 */
	@Test
	void plainSqlIsNotScopedAndMustFilterOnTheCurrentMarketItself() {
		MarketScope.run(ETHIOPIA, () -> {
			assertThat(jdbc.sql("select count(*) from cities").query(Integer.class).single()).isEqualTo(2);
			assertThat(jdbc.sql("select count(*) from cities where market_id = ?")
				.param(MarketScope.require())
				.query(Integer.class)
				.single()).isEqualTo(1);
		});
	}

}
