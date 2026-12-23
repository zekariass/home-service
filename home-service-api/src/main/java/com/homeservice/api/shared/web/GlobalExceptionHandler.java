package com.homeservice.api.shared.web;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error raised while handling a request into an RFC 9457 problem-details response
 * ({@code application/problem+json}).
 * <p>
 * Spring MVC's own exceptions (bad request bodies, unsupported methods, missing resources,
 * {@code ErrorResponseException} and {@code ResponseStatusException}) are handled by
 * {@link ResponseEntityExceptionHandler}. An exception class annotated with
 * {@link ResponseStatus @ResponseStatus} keeps that status; its {@code reason}, if set, becomes the
 * detail. Anything else is unexpected: it is logged with its stack trace and answered with a
 * generic 500 problem. A response never contains an exception's message or stack trace. Every
 * problem carries the request's {@code correlationId}, so support can find the log entry.
 * <p>
 * Logs name the matched route pattern (for example {@code /api/v1/customers/{id}}), never the raw
 * request path, because path segments can carry personal data.
 * <p>
 * The {@code title} and {@code detail} texts are developer-facing API messages, not user-facing
 * text: clients show their own translated messages based on the status and problem type.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	static final String CORRELATION_ID_PROPERTY = "correlationId";

	static final String UNEXPECTED_ERROR_DETAIL = "An unexpected error occurred.";

	static final String UNMATCHED_ROUTE = "<unmatched route>";

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetail> handleUnexpected(Exception exception, HttpServletRequest request) {
		String route = request.getMethod() + " " + routeOf(request);
		ResponseStatus declared = AnnotatedElementUtils.findMergedAnnotation(exception.getClass(),
				ResponseStatus.class);
		HttpStatus status = (declared != null) ? declared.code() : HttpStatus.INTERNAL_SERVER_ERROR;
		ProblemDetail problem = ProblemDetail.forStatus(status);
		if (declared != null && StringUtils.hasText(declared.reason())) {
			problem.setDetail(declared.reason());
		}
		else if (status.is5xxServerError()) {
			problem.setDetail(UNEXPECTED_ERROR_DETAIL);
		}
		if (status.is5xxServerError()) {
			log.error("Unexpected error handling {}", route, exception);
		}
		else {
			log.warn("{} answered {} for {}", route, status.value(), exception.getClass().getName());
		}
		addCorrelationId(problem, correlationId(request.getAttribute(CorrelationIdFilter.ATTRIBUTE)));
		return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
	}

	@Override
	protected ResponseEntity<Object> createResponseEntity(@Nullable Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		if (body instanceof ProblemDetail problem) {
			addCorrelationId(problem, correlationId(
					request.getAttribute(CorrelationIdFilter.ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)));
		}
		return super.createResponseEntity(body, headers, statusCode, request);
	}

	private static String routeOf(HttpServletRequest request) {
		return (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern)
				? pattern : UNMATCHED_ROUTE;
	}

	/** The MDC value, or the request attribute when the MDC is not set on this thread. */
	private static @Nullable String correlationId(@Nullable Object requestAttribute) {
		String fromMdc = MDC.get(CorrelationIdFilter.MDC_KEY);
		if (fromMdc != null) {
			return fromMdc;
		}
		return (requestAttribute instanceof String fromRequest) ? fromRequest : null;
	}

	private static void addCorrelationId(ProblemDetail problem, @Nullable String correlationId) {
		if (correlationId != null) {
			problem.setProperty(CORRELATION_ID_PROPERTY, correlationId);
		}
	}

}
