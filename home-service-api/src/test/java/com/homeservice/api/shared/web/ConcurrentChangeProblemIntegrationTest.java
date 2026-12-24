package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.PricedTestItem;
import com.homeservice.api.shared.persistence.PricedTestItemRepository;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The exceptions PostgreSQL, Hibernate and Spring really raise for a lost race are answered with
 * the 409 concurrent-change problem: a stale update of a versioned entity, a write a deferred
 * exclusion constraint refuses at commit, and a status-history transition from a stale status.
 * A unique violation and a status-history caller bug stay 500s. The web slice test ({@code GlobalExceptionHandlerTests}) covers
 * the HTTP side with constructed exceptions; this test proves the real exception chains are
 * recognised.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConcurrentChangeProblemIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final String RECORD_TYPE = "test.concurrent-change";

	static final Actor ACTOR = Actor.system("concurrent-change-test");

	static final String SOURCE = "concurrent-change-test";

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

	@Autowired
	StatusHistory history;

	@Autowired
	Clock clock;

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

	/**
	 * Deferred like scheduling's {@code occurrences_one_open_visit_per_start}, so the violation
	 * surfaces at commit; {@code on commit drop} removes the table afterwards (deferred checks run
	 * before on-commit actions, and the failed commit rolls everything back).
	 */
	@Test
	void aWriteRefusedByAnExclusionConstraintIsAConcurrentChangeProblem(CapturedOutput output) {
		Throwable refused = catchThrowable(() -> transaction.executeWithoutResult(status -> {
			jdbc.sql("""
					create temporary table test_concurrent_slots (
					    slot int NOT NULL,
					    CONSTRAINT test_concurrent_slots_one_per_slot
					        EXCLUDE USING btree (slot WITH =) DEFERRABLE INITIALLY DEFERRED
					) on commit drop""").update();
			jdbc.sql("insert into test_concurrent_slots (slot) values (4242)").update();
			jdbc.sql("insert into test_concurrent_slots (slot) values (4242)").update();
		}));
		int before = output.getAll().length();

		assertConcurrentChangeProblem(refused);
		// The real driver's constraint name reaches the log; the key values in its message do not.
		assertThat(output.getAll().substring(before)).contains("answered 409 for ")
			.contains("concurrent change (")
			.contains(": constraint test_concurrent_slots_one_per_slot")
			.doesNotContain("4242");
	}

	@Test
	void aStatusHistoryThatLostARaceIsAConcurrentChangeProblemNamedInTheLog(CapturedOutput output) {
		UUID recordId = UuidV7.next();
		MarketScope.run(ETHIOPIA, () -> transaction.executeWithoutResult(status -> history.recordTransition(
				new StatusChange(RECORD_TYPE, recordId, ETHIOPIA, null, "OPEN", "CREATE", ACTOR, SOURCE, null,
						clock.instant()))));

		// A stale caller: the record is OPEN, but this transition starts from CLOSED.
		Throwable stale = catchThrowable(() -> MarketScope.run(ETHIOPIA,
				() -> transaction.executeWithoutResult(status -> history.recordTransition(new StatusChange(RECORD_TYPE,
						recordId, ETHIOPIA, "CLOSED", "LOCKED", "LOCK", ACTOR, SOURCE, null, clock.instant())))));
		int before = output.getAll().length();

		assertConcurrentChangeProblem(stale);
		assertThat(output.getAll().substring(before))
			.contains(": Status history of " + RECORD_TYPE + " " + recordId + " is out of step");
	}

	@Test
	void aTransitionOfARecordWithoutHistoryIsACallerBugAndStaysA500() {
		Throwable bug = catchThrowable(() -> MarketScope.run(ETHIOPIA,
				() -> transaction.executeWithoutResult(status -> history.recordTransition(new StatusChange(RECORD_TYPE,
						UuidV7.next(), ETHIOPIA, "CLOSED", "OPEN", "OPEN", ACTOR, SOURCE, null, clock.instant())))));

		assertThat(bug).isInstanceOf(IllegalStateException.class);
		assertThat(respond(bug).getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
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
