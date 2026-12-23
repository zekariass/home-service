package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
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
		String body = mvc.perform(get("/test/unexpected").header(CorrelationIdFilter.HEADER, "trace-500"))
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
			.doesNotContain("IllegalStateException")
			.doesNotContain("FailingController")
			.doesNotContain("\tat ");
	}

	@Test
	void unexpectedExceptionIsLoggedWithItsStackTrace(CapturedOutput output) throws Exception {
		mvc.perform(get("/test/unexpected")).andExpect(status().isInternalServerError());

		assertThat(output.getAll()).contains("Unexpected error handling GET /test/unexpected")
			.contains("java.lang.IllegalStateException: " + SECRET_MESSAGE)
			.contains("FailingController.unexpected");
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
	void springMvcExceptionIsAProblem() throws Exception {
		mvc.perform(post("/test/unexpected").with(csrf()))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(405));
	}

	@RestController
	static class FailingController {

		@GetMapping("/test/unexpected")
		String unexpected() {
			throw new IllegalStateException(SECRET_MESSAGE);
		}

		@GetMapping("/test/not-found")
		String notFound() {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such thing");
		}

	}

}
