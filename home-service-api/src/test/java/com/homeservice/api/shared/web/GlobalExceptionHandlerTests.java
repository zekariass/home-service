package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import jakarta.persistence.OptimisticLockException;

import org.hibernate.StaleObjectStateException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

import com.homeservice.api.OpenApiContract;
import com.homeservice.api.administration.StatusHistoryConflictException;

/**
 * Web slice test of the problem-details error handling, using a controller that exists only in
 * this test. The real API denies every non-actuator request until P0.12, so a slice test is the
 * only way to reach a controller today.
 */
@WebMvcTest(controllers = GlobalExceptionHandlerTests.FailingController.class)
@ActiveProfiles("test")
@Import(GlobalExceptionHandlerTests.FailingController.class)
@WithMockUser
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTests {

	private static final String SECRET_MESSAGE = "internal detail that must not leak";

	private static final UUID RECORD_ID = UUID.fromString("01a2a257-0000-7000-8000-00000000c0fe");

	/** Like the real ones: record type, ID and statuses only, which is safe to log. */
	private static final String STATUS_HISTORY_MESSAGE = "Status history of test-record " + RECORD_ID
			+ " is out of step: its last recorded status is OPEN, but this transition starts from CLOSED";

	private static final String SQL_DETAIL = "Key (agreement_id, starts_at)=(fake-key) conflicts with existing key";

	@Autowired
	MockMvc mvc;

	@Test
	void unexpectedExceptionIsAGeneric500ProblemWithoutItsMessage() throws Exception {
		String body = mvc.perform(get("/test/unexpected/1").header(CorrelationIdFilter.HEADER, "trace-500"))
			.andExpect(status().isInternalServerError())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(500))
			.andExpect(jsonPath("$.title").value("Internal Server Error"))
			.andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.UNEXPECTED_ERROR_DETAIL))
			.andExpect(jsonPath("$.correlationId").value("trace-500"))
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(body).doesNotContain(SECRET_MESSAGE)
			.doesNotContain("RuntimeException")
			.doesNotContain("FailingController")
			.doesNotContain("\tat ");
	}

	@Test
	void unexpectedExceptionIsLoggedWithItsStackTraceAndRoutePatternButNotThePath(CapturedOutput output)
			throws Exception {
		// The captured output includes earlier tests of this class; check only this request's.
		int before = output.getAll().length();
		mvc.perform(get("/test/unexpected/fake-segment-0000")).andExpect(status().isInternalServerError());

		assertThat(output.getAll().substring(before)).contains("ERROR")
			.contains("Unexpected error handling GET /test/unexpected/{id}")
			.contains("java.lang.RuntimeException: " + SECRET_MESSAGE)
			.contains("FailingController.unexpected")
			.doesNotContain("fake-segment-0000");
	}

	@Test
	void responseStatusAnnotatedExceptionKeepsItsStatus(CapturedOutput output) throws Exception {
		int before = output.getAll().length();
		String body = mvc.perform(get("/test/annotated-not-found"))
			.andExpect(status().isNotFound())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(404))
			.andExpect(jsonPath("$.title").value("Not Found"))
			.andExpect(jsonPath("$.detail").doesNotExist())
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(body).doesNotContain(SECRET_MESSAGE);
		assertThat(output.getAll().substring(before)).contains("WARN")
			.contains("GET /test/annotated-not-found answered 404")
			.doesNotContain("Unexpected error handling")
			.doesNotContain(SECRET_MESSAGE);
	}

	@Test
	void responseStatusReasonBecomesTheDetail() throws Exception {
		mvc.perform(get("/test/annotated-gone"))
			.andExpect(status().isGone())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(410))
			.andExpect(jsonPath("$.detail").value("Offer withdrawn"));
	}

	@Test
	void exceptionInAnAsyncRequestIsAProblemWithTheCorrelationId() throws Exception {
		MvcResult started = mvc.perform(get("/test/async-failure").header(CorrelationIdFilter.HEADER, "trace-async"))
			.andExpect(request().asyncStarted())
			.andReturn();

		mvc.perform(asyncDispatch(started))
			.andExpect(status().isInternalServerError())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.UNEXPECTED_ERROR_DETAIL))
			.andExpect(jsonPath("$.correlationId").value("trace-async"));
	}

	@Test
	void responseStatusExceptionIsAProblemWithItsStatus() throws Exception {
		mvc.perform(get("/test/not-found").header(CorrelationIdFilter.HEADER, "trace-404"))
			.andExpect(status().isNotFound())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(404))
			.andExpect(jsonPath("$.title").value("Not Found"))
			.andExpect(jsonPath("$.correlationId").value("trace-404"));
	}

	@Test
	void correlationIdComesFromTheRequestWhenTheMdcIsEmpty() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/test/unexpected/1");
		request.setAttribute(CorrelationIdFilter.ATTRIBUTE, "from-request");

		ProblemDetail problem = new GlobalExceptionHandler()
			.handleUnexpected(new RuntimeException(SECRET_MESSAGE), request)
			.getBody();

		assertThat(problem).isNotNull();
		assertThat(problem.getProperties()).containsEntry(GlobalExceptionHandler.CORRELATION_ID_PROPERTY,
				"from-request");
	}

	@Test
	void springMvcExceptionIsAProblem() throws Exception {
		mvc.perform(post("/test/unexpected/1").with(csrf()))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(405));
	}

	@ParameterizedTest
	@ValueSource(strings = { "object-optimistic-lock", "jpa-optimistic-lock", "hibernate-stale-state",
			"status-history", "exclusion-violation", "wrapped-optimistic-lock" })
	void concurrentChangeIsA409ProblemThatSaysReloadAndRetry(String kind, CapturedOutput output) throws Exception {
		// The captured output includes earlier tests of this class; check only this request's.
		int before = output.getAll().length();
		String body = mvc
			.perform(get("/test/concurrent/{kind}/fake-segment-0000", kind).header(CorrelationIdFilter.HEADER,
					"trace-409"))
			.andExpect(status().isConflict())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.type").value(GlobalExceptionHandler.CONCURRENT_CHANGE_TYPE))
			.andExpect(jsonPath("$.title").value(GlobalExceptionHandler.CONCURRENT_CHANGE_TITLE))
			.andExpect(jsonPath("$.status").value(409))
			.andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.CONCURRENT_CHANGE_DETAIL))
			.andExpect(jsonPath("$.correlationId").value("trace-409"))
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(body).doesNotContain(SECRET_MESSAGE)
			.doesNotContain(SQL_DETAIL)
			.doesNotContain("Exception")
			.doesNotContain("\tat ");
		assertThat(output.getAll().substring(before)).contains("WARN")
			.contains("GET /test/concurrent/{kind}/{id} answered 409 for ")
			.contains(": concurrent change (")
			.doesNotContain("Unexpected error handling")
			.doesNotContain(SECRET_MESSAGE)
			.doesNotContain(SQL_DETAIL)
			.doesNotContain("fake-segment-0000");
	}

	@Test
	void concurrentChangeProblemMatchesTheSharedContract() throws Exception {
		OpenApiContract contract = OpenApiContract.load();
		OpenApiContract.Response documented = new OpenApiContract.Response(contract,
				contract.at("./modules/shared.yaml#/components/responses/ConcurrentChange"));
		String body = mvc.perform(get("/test/concurrent/object-optimistic-lock/1"))
			.andExpect(status().isConflict())
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(documented.mediaTypes()).containsExactly(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		assertThat(documented.headers()).containsExactly(CorrelationIdFilter.HEADER);
		assertThat(contract.violations(JsonMapper.shared().readValue(body, Object.class),
				documented.schema(MediaType.APPLICATION_PROBLEM_JSON_VALUE)))
			.isEmpty();
		assertThat(documented.example(MediaType.APPLICATION_PROBLEM_JSON_VALUE)).isInstanceOfSatisfying(
				Map.class,
				example -> assertThat(example).containsEntry("type", GlobalExceptionHandler.CONCURRENT_CHANGE_TYPE)
					.containsEntry("title", GlobalExceptionHandler.CONCURRENT_CHANGE_TITLE)
					.containsEntry("status", 409)
					.containsEntry("detail", GlobalExceptionHandler.CONCURRENT_CHANGE_DETAIL));
	}

	@ParameterizedTest
	@ValueSource(strings = { "unique-violation", "check-violation", "pessimistic-lock" })
	void otherDatabaseFailuresStayGeneric500Problems(String kind) throws Exception {
		String body = mvc.perform(get("/test/concurrent/{kind}/1", kind))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.type").doesNotExist())
			.andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.UNEXPECTED_ERROR_DETAIL))
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(body).doesNotContain(SQL_DETAIL);
	}

	@Test
	void aModuleExceptionWithItsOwnStatusKeepsItEvenWhenCausedByAConcurrentChange() throws Exception {
		mvc.perform(get("/test/concurrent/module-handled/1"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").doesNotExist())
			.andExpect(jsonPath("$.detail").value("The slot is taken"));
	}

	@Test
	void theLogLineNamesAMarkedConflictByItsSafeMessage(CapturedOutput output) throws Exception {
		int before = output.getAll().length();
		mvc.perform(get("/test/concurrent/status-history/1")).andExpect(status().isConflict());

		assertThat(output.getAll().substring(before)).contains("WARN")
			.contains("GET /test/concurrent/{kind}/{id} answered 409 for "
					+ StatusHistoryConflictException.class.getName() + ": concurrent change ("
					+ StatusHistoryConflictException.class.getName() + "): " + STATUS_HISTORY_MESSAGE);
	}

	@Test
	void theLogLineNamesTheViolatedExclusionConstraintButNoValues(CapturedOutput output) throws Exception {
		int before = output.getAll().length();
		mvc.perform(get("/test/concurrent/exclusion-violation-translated/1")).andExpect(status().isConflict());

		assertThat(output.getAll().substring(before)).contains("WARN")
			.contains("GET /test/concurrent/{kind}/{id} answered 409 for "
					+ DataIntegrityViolationException.class.getName() + ": concurrent change ("
					+ SQLException.class.getName() + "): constraint occurrences_one_open_visit_per_start")
			.doesNotContain(SECRET_MESSAGE)
			.doesNotContain(SQL_DETAIL)
			.doesNotContain("fake-key");
	}

	@Test
	void aWrappedModuleExceptionWithItsOwnStatusStopsTheSearchForAConcurrentChange() throws Exception {
		// Unannotated wrapper -> @ResponseStatus module exception -> optimistic-locking failure: the
		// module decided how to answer the race, so it is not turned into a concurrent-change
		// problem. (The handler reads @ResponseStatus on the thrown exception only, so the
		// wrapper is the generic 500 it was before.)
		mvc.perform(get("/test/concurrent/wrapped-module-handled/1"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.type").doesNotExist())
			.andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.UNEXPECTED_ERROR_DETAIL));
	}

	@Test
	void aCallerBugInTheStatusHistoryIsNotAConcurrentChange() throws Exception {
		mvc.perform(get("/test/concurrent/status-history-without-history/1"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.type").doesNotExist());
	}

	@RestController
	static class FailingController {

		@GetMapping("/test/concurrent/{kind}/{id}")
		String concurrent(@PathVariable String kind, @PathVariable String id) throws Exception {
			throw switch (kind) {
				case "object-optimistic-lock" -> new ObjectOptimisticLockingFailureException(SECRET_MESSAGE, null);
				case "jpa-optimistic-lock" -> new OptimisticLockException(SECRET_MESSAGE);
				case "hibernate-stale-state" -> new StaleObjectStateException(SECRET_MESSAGE, UUID.randomUUID());
				case "status-history" -> new StatusHistoryConflictException("test-record", RECORD_ID,
						STATUS_HISTORY_MESSAGE);
				case "exclusion-violation" -> new DataIntegrityViolationException(SECRET_MESSAGE,
						new SQLException(SQL_DETAIL, "23P01"));
				case "wrapped-optimistic-lock" ->
					new IllegalStateException(SECRET_MESSAGE, new OptimisticLockException(SQL_DETAIL));
				case "unique-violation" -> new DuplicateKeyException(SECRET_MESSAGE, new SQLException(SQL_DETAIL, "23505"));
				case "check-violation" -> new DataIntegrityViolationException(SECRET_MESSAGE,
						new SQLException(SQL_DETAIL, "23514"));
				case "pessimistic-lock" -> new PessimisticLockingFailureException(SECRET_MESSAGE,
						new SQLException(SQL_DETAIL, "40P01"));
				case "module-handled" -> new SlotTakenException(new OptimisticLockException(SQL_DETAIL));
				case "wrapped-module-handled" -> new IllegalStateException(SECRET_MESSAGE,
						new SlotTakenException(new OptimisticLockException(SQL_DETAIL)));
				case "exclusion-violation-translated" -> new DataIntegrityViolationException(SECRET_MESSAGE,
						new ConstraintViolationException(SQL_DETAIL, new SQLException(SQL_DETAIL, "23P01"),
								"occurrences_one_open_visit_per_start"));
				// What JdbcStatusHistory throws for a record without history: a caller bug.
				case "status-history-without-history" -> new IllegalStateException(STATUS_HISTORY_MESSAGE);
				default -> new IllegalArgumentException(kind);
			};
		}

		@GetMapping("/test/unexpected/{id}")
		String unexpected(@PathVariable String id) {
			throw new RuntimeException(SECRET_MESSAGE);
		}

		@GetMapping("/test/annotated-not-found")
		String annotatedNotFound() {
			throw new AnnotatedNotFoundException(SECRET_MESSAGE);
		}

		@GetMapping("/test/annotated-gone")
		String annotatedGone() {
			throw new AnnotatedGoneException(SECRET_MESSAGE);
		}

		@GetMapping("/test/async-failure")
		Callable<String> asyncFailure() {
			return () -> {
				throw new RuntimeException(SECRET_MESSAGE);
			};
		}

		@GetMapping("/test/not-found")
		String notFound() {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such thing");
		}

	}

	@ResponseStatus(HttpStatus.NOT_FOUND)
	static class AnnotatedNotFoundException extends RuntimeException {

		AnnotatedNotFoundException(String message) {
			super(message);
		}

	}

	@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The slot is taken")
	static class SlotTakenException extends RuntimeException {

		SlotTakenException(Throwable cause) {
			super(SECRET_MESSAGE, cause);
		}

	}

	@ResponseStatus(code = HttpStatus.GONE, reason = "Offer withdrawn")
	static class AnnotatedGoneException extends RuntimeException {

		AnnotatedGoneException(String message) {
			super(message);
		}

	}

}
