package com.homeservice.api.billing.payment.web;

import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.homeservice.api.billing.payment.PaymentGatewayRouter;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * Resolves a webhook path's gateway and market code to the market and the gateway's adapter, or
 * throws {@link WebhookEndpointNotFoundException} (404) when the market does not exist or does not
 * route a payment method to the gateway. {@link WebhookEndpointInterceptor} calls it before the body
 * is read; the controller calls it again for the values.
 */
@Component
class WebhookEndpoints {

	private static final Pattern GATEWAY = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final PaymentGatewayRouter router;

	private final MarketLookup markets;

	WebhookEndpoints(PaymentGatewayRouter router, MarketLookup markets) {
		this.router = router;
		this.markets = markets;
	}

	Endpoint resolve(String gateway, String marketCode) {
		if (!GATEWAY.matcher(gateway).matches() || !MARKET_CODE.matcher(marketCode).matches()) {
			throw new WebhookEndpointNotFoundException();
		}
		UUID marketId = this.markets.findMarketId(marketCode).orElseThrow(WebhookEndpointNotFoundException::new);
		PaymentGateway adapter = this.router.enabledGateway(marketCode, gateway)
			.orElseThrow(WebhookEndpointNotFoundException::new);
		return new Endpoint(marketId, adapter);
	}

	record Endpoint(UUID marketId, PaymentGateway adapter) {
	}

}
