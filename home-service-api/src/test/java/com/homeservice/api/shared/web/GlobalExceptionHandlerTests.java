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

import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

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
		mvc.perform(get("/test/unexpected/fake-segment-0000")).andExpect(status().isInternalServerError());

		assertThat(output.getAll()).contains("ERROR")
			.contains("Unexpected error handling GET /test/unexpected/{id}")
			.contains("java.lang.RuntimeException: " + SECRET_MESSAGE)
			.contains("FailingController.unexpected")
			.doesNotContain("fake-segment-0000");
	}

	@Test
	void responseStatusAnnotatedExceptionKeepsItsStatus(CapturedOutput output) throws Exception {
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
		assertThat(output.getAll()).contains("WARN")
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

	@RestController
	static class FailingController {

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

	@ResponseStatus(code = HttpStatus.GONE, reason = "Offer withdrawn")
	static class AnnotatedGoneException extends RuntimeException {

		AnnotatedGoneException(String message) {
			super(message);
		}

	}

}
