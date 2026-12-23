package com.homeservice.api.shared.market;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Sets the current market for an API request from the {@value #HEADER} header, a market code
 * such as {@code ET}. Without the header the request has no current market. A header that is not
 * a known market code is answered with a 400 problem, through the same exception handling as
 * controller errors.
 * <p>
 * Provisional: P0.12 (identity and access) replaces the header with the market the authenticated
 * user is permitted to act in. The filter runs after Spring Security for that reason.
 */
class MarketScopeFilter extends OncePerRequestFilter {

	/** Request header naming the market a request acts in. */
	static final String HEADER = "X-Market";

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final MarketLookup markets;

	private final HandlerExceptionResolver exceptionResolver;

	MarketScopeFilter(MarketLookup markets, HandlerExceptionResolver exceptionResolver) {
		this.markets = markets;
		this.exceptionResolver = exceptionResolver;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String code = request.getHeader(HEADER);
		if (code == null) {
			chain.doFilter(request, response);
			return;
		}
		Optional<UUID> marketId = MARKET_CODE.matcher(code).matches() ? markets.findMarketId(code) : Optional.empty();
		if (marketId.isEmpty()) {
			exceptionResolver.resolveException(request, response, null, new UnknownMarketException());
			return;
		}
		try {
			MarketScope.callThrowing(marketId.get(), () -> {
				chain.doFilter(request, response);
				return null;
			});
		}
		catch (IOException | ServletException | RuntimeException | Error ex) {
			throw ex;
		}
		catch (Throwable ex) {
			throw new ServletException(ex);
		}
	}

}
