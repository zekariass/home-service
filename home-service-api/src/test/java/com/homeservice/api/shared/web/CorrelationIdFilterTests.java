package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTests {

	private final CorrelationIdFilter filter = new CorrelationIdFilter();

	@Test
	void correlationIdIsInTheMdcDuringTheRequestAndRemovedAfterwards() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
		request.addHeader(CorrelationIdFilter.HEADER, "abc-123");
		AtomicReference<String> seenInChain = new AtomicReference<>();

		filter.doFilter(request, new MockHttpServletResponse(),
				(req, res) -> seenInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

		assertThat(seenInChain).hasValue("abc-123");
		assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
	}

	@Test
	void asyncDispatchReusesTheRequestsCorrelationIdInTheMdc() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
		request.setDispatcherType(DispatcherType.ASYNC);
		request.setAttribute(CorrelationIdFilter.ATTRIBUTE, "first-dispatch-id");
		request.addHeader(CorrelationIdFilter.HEADER, "ignored-on-async");
		AtomicReference<String> seenInChain = new AtomicReference<>();

		filter.doFilter(request, new MockHttpServletResponse(),
				(req, res) -> seenInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

		assertThat(seenInChain).hasValue("first-dispatch-id");
		assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
	}

	@Test
	void mdcIsClearedEvenWhenTheRequestFails() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");

		assertThatExceptionOfType(ServletException.class).isThrownBy(() -> filter.doFilter(request,
				new MockHttpServletResponse(), (req, res) -> {
					throw new ServletException("boom");
				}));

		assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
	}

	@Test
	void sixtyFourCharactersIsTheLongestSafeValue() {
		assertThat(CorrelationIdFilter.isSafe("a".repeat(64))).isTrue();
		assertThat(CorrelationIdFilter.isSafe("a".repeat(65))).isFalse();
		assertThat(CorrelationIdFilter.isSafe("")).isFalse();
		assertThat(CorrelationIdFilter.isSafe(null)).isFalse();
	}

}
