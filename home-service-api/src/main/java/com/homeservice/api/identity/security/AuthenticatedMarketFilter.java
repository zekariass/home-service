package com.homeservice.api.identity.security;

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

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.shared.market.MarketLookup;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Runs a customer's or provider's request in their account's market: everything after this filter,
 * including the shared {@code MarketScopeFilter}, sees that market as current. An {@code X-Market}
 * header naming a different known market is answered with 403. A header that names no known market
 * is left to the shared filter, which answers 400. Staff and anonymous requests pass through: their
 * market comes from the header.
 * <p>
 * Runs inside the security filter chain, after the bearer token has been authenticated. Not a bean,
 * so the servlet container does not register it a second time.
 */
final class AuthenticatedMarketFilter extends OncePerRequestFilter {

	static final String MARKET_HEADER = "X-Market";

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final MarketLookup markets;

	private final HandlerExceptionResolver exceptionResolver;

	AuthenticatedMarketFilter(MarketLookup markets, HandlerExceptionResolver exceptionResolver) {
		this.markets = markets;
		this.exceptionResolver = exceptionResolver;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		UUID accountMarket = CurrentUser.find().map(AuthenticatedUser::marketId).orElse(null);
		if (accountMarket == null) {
			chain.doFilter(request, response);
			return;
		}
		String code = request.getHeader(MARKET_HEADER);
		Optional<UUID> named = (code != null && MARKET_CODE.matcher(code).matches()) ? markets.findMarketId(code)
				: Optional.empty();
		if (named.isPresent() && !named.get().equals(accountMarket)) {
			exceptionResolver.resolveException(request, response, null, new MarketNotPermittedException());
			return;
		}
		try {
			MarketScope.call(accountMarket, () -> {
				try {
					chain.doFilter(request, response);
				}
				catch (IOException | ServletException ex) {
					throw new FilterFailure(ex);
				}
				return null;
			});
		}
		catch (FilterFailure failure) {
			if (failure.getCause() instanceof IOException io) {
				throw io;
			}
			throw (ServletException) failure.getCause();
		}
	}

	/** Carries a checked exception out of the scoped call. */
	private static final class FilterFailure extends RuntimeException {

		FilterFailure(Exception cause) {
			super(cause);
		}

	}

}
