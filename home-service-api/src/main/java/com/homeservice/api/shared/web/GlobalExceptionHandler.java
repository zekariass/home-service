package com.homeservice.api.shared.web;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error raised while handling a request into an RFC 9457 problem-details response
 * ({@code application/problem+json}).
 * <p>
 * Spring MVC's own exceptions (bad request bodies, unsupported methods, missing resources,
 * {@code ErrorResponseException} and {@code ResponseStatusException}) are handled by
 * {@link ResponseEntityExceptionHandler}. Anything else is unexpected: it is logged with its stack
 * trace and answered with a generic 500 problem that never contains the exception's message or
 * stack trace. Every problem carries the request's {@code correlationId}, so support can find the
 * log entry.
 * <p>
 * The {@code title} and {@code detail} texts are developer-facing API messages, not user-facing
 * text: clients show their own translated messages based on the status and problem type.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	static final String CORRELATION_ID_PROPERTY = "correlationId";

	static final String UNEXPECTED_ERROR_DETAIL = "An unexpected error occurred.";

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetail> handleUnexpected(Exception exception, HttpServletRequest request) {
		log.error("Unexpected error handling {} {}", request.getMethod(), request.getRequestURI(), exception);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
				UNEXPECTED_ERROR_DETAIL);
		addCorrelationId(problem);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
			.contentType(MediaType.APPLICATION_PROBLEM_JSON)
			.body(problem);
	}

	@Override
	protected ResponseEntity<Object> createResponseEntity(@Nullable Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		if (body instanceof ProblemDetail problem) {
			addCorrelationId(problem);
		}
		return super.createResponseEntity(body, headers, statusCode, request);
	}

	private static void addCorrelationId(ProblemDetail problem) {
		String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
		if (correlationId != null) {
			problem.setProperty(CORRELATION_ID_PROPERTY, correlationId);
		}
	}

}
