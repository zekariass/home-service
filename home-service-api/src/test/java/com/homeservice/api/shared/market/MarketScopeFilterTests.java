package com.homeservice.api.shared.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

class MarketScopeFilterTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	private final Map<String, UUID> knownMarkets = Map.of("ET", ETHIOPIA);

	private final AtomicReference<@Nullable Exception> resolved = new AtomicReference<>();

	private final HandlerExceptionResolver resolver = (request, response, handler, ex) -> {
		resolved.set(ex);
		response.setStatus(400);
		return new ModelAndView();
	};

	private final MarketScopeFilter filter = new MarketScopeFilter(code -> Optional.ofNullable(knownMarkets.get(code)),
			resolver);

	@Test
	void withoutTheHeaderTheRequestHasNoMarket() throws Exception {
		AtomicReference<Optional<UUID>> seen = new AtomicReference<>();

		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/markets"), new MockHttpServletResponse(),
				(req, res) -> seen.set(MarketScope.current()));

		assertThat(seen.get()).isEmpty();
	}

	@Test
	void theHeadersMarketIsCurrentWhileTheRequestIsHandled() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/markets");
		request.addHeader(MarketScopeFilter.HEADER, "ET");
		AtomicReference<Optional<UUID>> seen = new AtomicReference<>();

		filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set(MarketScope.current()));

		assertThat(seen.get()).contains(ETHIOPIA);
		assertThat(MarketScope.current()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "ZZ", "et", "ETH", "", "E" })
	void anUnknownOrMalformedMarketIsRejectedBeforeTheRequestIsHandled(String header) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/markets");
		request.addHeader(MarketScopeFilter.HEADER, header);
		MockHttpServletResponse response = new MockHttpServletResponse();
		AtomicReference<Boolean> handled = new AtomicReference<>(false);

		filter.doFilter(request, response, (req, res) -> handled.set(true));

		assertThat(handled.get()).isFalse();
		assertThat(resolved.get()).isInstanceOf(UnknownMarketException.class);
		assertThat(response.getStatus()).isEqualTo(400);
	}

}
