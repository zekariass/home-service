package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.PricedTestItem;
import com.homeservice.api.shared.persistence.PricedTestItemRepository;

/**
 * The exceptions PostgreSQL, Hibernate and Spring really raise for a lost race are answered with
 * the 409 concurrent-change problem: a stale update of a versioned entity, and a write an
 * exclusion constraint refuses. The web slice test ({@code GlobalExceptionHandlerTests}) covers
 * the HTTP side with constructed exceptions; this test proves the real exception chains are
 * recognised.
 */
@IntegrationTest
class ConcurrentChangeProblemIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	@Autowired
	GlobalExceptionHandler handler;

	@Autowired
	PricedTestItemRepository items;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	JdbcClient jdbc;

	private final List<UUID> created = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		created.forEach(id -> jdbc.sql("delete from test_priced_items where id = ?").param(id).update());
	}

	@Test
	void aStaleUpdateOfAVersionedEntityIsAConcurrentChangeProblem() {
		PricedTestItem item = MarketScope.call(ETHIOPIA, () -> items
			.save(new PricedTestItem("TC-0000-0001", "Fixture item", Money.of("100.00", "ETB"), currencies.require("ETB"))));
		created.add(item.getId());
		PricedTestItem first = MarketScope.call(ETHIOPIA, () -> items.findById(item.getId()).orElseThrow());
		PricedTestItem second = MarketScope.call(ETHIOPIA, () -> items.findById(item.getId()).orElseThrow());
		first.reprice(Money.of("110.00", "ETB"), currencies.require("ETB"));
		MarketScope.run(ETHIOPIA, () -> items.save(first));
		second.reprice(Money.of("90.00", "ETB"), currencies.require("ETB"));

		Throwable stale = catchThrowable(() -> MarketScope.run(ETHIOPIA, () -> items.save(second)));

		assertConcurrentChangeProblem(stale);
	}

	@Test
	void aWriteRefusedByAnExclusionConstraintIsAConcurrentChangeProblem() {
		Throwable refused = catchThrowable(() -> transaction.executeWithoutResult(status -> {
			status.setRollbackOnly();
			jdbc.sql("""
					create temporary table test_concurrent_slots (
					    slot int NOT NULL,
					    EXCLUDE USING btree (slot WITH =)
					) on commit drop""").update();
			jdbc.sql("insert into test_concurrent_slots (slot) values (1)").update();
			jdbc.sql("insert into test_concurrent_slots (slot) values (1)").update();
		}));

		assertConcurrentChangeProblem(refused);
	}

	@Test
	void aUniqueViolationIsNotAConcurrentChangeProblem() {
		PricedTestItem item = MarketScope.call(ETHIOPIA, () -> items
			.save(new PricedTestItem("TC-0000-0002", "Fixture item", Money.of("1.00", "ETB"), currencies.require("ETB"))));
		created.add(item.getId());

		Throwable duplicate = catchThrowable(() -> MarketScope.call(ETHIOPIA, () -> items
			.save(new PricedTestItem("TC-0000-0002", "Fixture item", Money.of("2.00", "ETB"), currencies.require("ETB")))));

		assertThat(duplicate).isNotNull();
		assertThat(respond(duplicate).getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
	}

	private void assertConcurrentChangeProblem(Throwable exception) {
		assertThat(exception).isInstanceOf(Exception.class);
		ResponseEntity<ProblemDetail> response = respond(exception);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		ProblemDetail problem = response.getBody();
		assertThat(problem).isNotNull();
		assertThat(problem.getType()).hasToString(GlobalExceptionHandler.CONCURRENT_CHANGE_TYPE);
		assertThat(problem.getDetail()).isEqualTo(GlobalExceptionHandler.CONCURRENT_CHANGE_DETAIL);
		assertThat(problem.getProperties()).containsEntry(GlobalExceptionHandler.CORRELATION_ID_PROPERTY, "trace-race");
	}

	private ResponseEntity<ProblemDetail> respond(Throwable exception) {
		MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/v1/test/race");
		request.setAttribute(CorrelationIdFilter.ATTRIBUTE, "trace-race");
		return handler.handleUnexpected((Exception) exception, request);
	}

}
