package com.homeservice.api.identity.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticationRequiredException;

/**
 * Renders the security filter chain's 401 and 403 answers as RFC 9457 problems through the shared
 * exception handling, so they look like every other error and carry the correlation ID. The 401
 * also keeps the standard {@code WWW-Authenticate: Bearer} header (RFC 6750).
 */
final class ProblemSecurityHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

	private final BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();

	private final HandlerExceptionResolver exceptionResolver;

	ProblemSecurityHandlers(HandlerExceptionResolver exceptionResolver) {
		this.exceptionResolver = exceptionResolver;
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException authException) {
		bearer.commence(request, response, authException);
		exceptionResolver.resolveException(request, response, null, new AuthenticationRequiredException());
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
			AccessDeniedException accessDeniedException) {
		exceptionResolver.resolveException(request, response, null, new AccessNotPermittedException());
	}

}
