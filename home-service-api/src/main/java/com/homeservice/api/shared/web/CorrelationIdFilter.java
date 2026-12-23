package com.homeservice.api.shared.web;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request a correlation ID (Design §15.6). A caller-supplied {@value #HEADER} is
 * reused when it is a safe value (1 to 64 letters, digits or hyphens); anything else is replaced
 * with a new random UUID, so untrusted input never reaches the logs. The ID is put in the logging
 * MDC as {@value #MDC_KEY} for the duration of the request, echoed in the response header, and
 * removed from the MDC afterwards.
 * <p>
 * The filter runs just after the highest precedence (leaving that slot to Spring Boot's
 * character-encoding filter), well before Spring Security, so responses that security rejects
 * (401, 403) carry the header too. It also runs on async and error dispatches, reusing the
 * request's ID, so work resumed after a {@code Callable} or {@code DeferredResult}, and errors
 * rendered by the container's error page, are logged with it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class CorrelationIdFilter extends OncePerRequestFilter {

	/** Request and response header carrying the correlation ID. */
	public static final String HEADER = "X-Correlation-Id";

	/** Logging MDC key holding the correlation ID. */
	public static final String MDC_KEY = "correlationId";

	/** Request attribute holding the correlation ID, for code running outside the MDC's thread. */
	public static final String ATTRIBUTE = CorrelationIdFilter.class.getName() + ".id";

	private static final Pattern SAFE_VALUE = Pattern.compile("[A-Za-z0-9-]{1,64}");

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		String correlationId = resolve(request);
		request.setAttribute(ATTRIBUTE, correlationId);
		response.setHeader(HEADER, correlationId);
		MDC.put(MDC_KEY, correlationId);
		try {
			filterChain.doFilter(request, response);
		}
		finally {
			MDC.remove(MDC_KEY);
		}
	}

	@Override
	protected boolean shouldNotFilterAsyncDispatch() {
		return false;
	}

	@Override
	protected boolean shouldNotFilterErrorDispatch() {
		return false;
	}

	private static String resolve(HttpServletRequest request) {
		if (request.getAttribute(ATTRIBUTE) instanceof String existing) {
			return existing;
		}
		String supplied = request.getHeader(HEADER);
		return isSafe(supplied) ? supplied : UUID.randomUUID().toString();
	}

	static boolean isSafe(@Nullable String value) {
		return value != null && SAFE_VALUE.matcher(value).matches();
	}

}
