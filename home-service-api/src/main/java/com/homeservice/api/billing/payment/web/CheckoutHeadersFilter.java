package com.homeservice.api.billing.payment.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Sends {@code Cache-Control: no-store} and {@code Referrer-Policy: no-referrer} on every answer of
 * the checkout and payment-link operations, problems included (contract billing.yaml, "PAYMENT-LINK
 * TOKEN"): they can hold a gateway's checkout URL, a payment link's URL or answer a request that
 * carried a token. Set before the request is handled, so Spring Security's default cache headers
 * (written only when none is set) leave them as they are.
 */
@Component
class CheckoutHeadersFilter extends OncePerRequestFilter {

	static final String NO_REFERRER = "no-referrer";

	private static final PathPattern[] PATHS = { PathPatternParser.defaultInstance.parse("/api/v1/payment-links/**"),
			PathPatternParser.defaultInstance.parse("/api/v1/invoices/{invoiceId}/checkout"),
			PathPatternParser.defaultInstance.parse("/api/v1/invoices/{invoiceId}/payment-attempts"),
			PathPatternParser.defaultInstance.parse("/api/v1/payment-attempts/**"),
			PathPatternParser.defaultInstance.parse("/api/v1/admin/invoices/{invoiceId}/payment-links"),
			PathPatternParser.defaultInstance.parse("/api/v1/admin/payment-links/{linkId}/revocation") };

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		org.springframework.http.server.PathContainer path = org.springframework.http.server.PathContainer
			.parsePath(request.getRequestURI().substring(request.getContextPath().length()));
		for (PathPattern pattern : PATHS) {
			if (pattern.matches(path)) {
				return false;
			}
		}
		return true;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		response.setHeader("Referrer-Policy", NO_REFERRER);
		chain.doFilter(request, response);
	}

}
