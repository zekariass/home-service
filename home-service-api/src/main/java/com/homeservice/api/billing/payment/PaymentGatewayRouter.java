package com.homeservice.api.billing.payment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * Selects the gateway for a market and payment method from configuration
 * ({@code home-service.payments.markets}, Design §10.2). Refuses to start when a market names a
 * gateway that has no adapter, or routes to a development-only adapter (the fake) outside the
 * {@code local} and {@code test} environments.
 * <p>
 * Routing and failover between gateways (Design §10.2: "if gateway A is down ... offer the same
 * method through gateway B") is not built: each method has one gateway (follow-up, Phase 1b).
 */
@Component
public class PaymentGatewayRouter {

	private static final Set<String> DEVELOPMENT_ENVIRONMENTS = Set.of("local", "test");

	private final Map<String, PaymentGateway> gateways = new HashMap<>();

	private final PaymentProperties properties;

	private final MarketLookup markets;

	PaymentGatewayRouter(List<PaymentGateway> adapters, PaymentProperties properties, MarketLookup markets,
			@Value("${home-service.environment}") String environment) {
		for (PaymentGateway adapter : adapters) {
			if (this.gateways.put(adapter.id(), adapter) != null) {
				throw new IllegalStateException("Two payment gateway adapters have the ID " + adapter.id());
			}
		}
		this.properties = properties;
		this.markets = markets;
		properties.markets().forEach((code, market) -> market.methods().forEach((method, gatewayId) -> {
			PaymentGateway gateway = this.gateways.get(gatewayId);
			if (gateway == null) {
				throw new IllegalStateException("home-service.payments.markets." + code + ".methods." + method
						+ " names gateway " + gatewayId + ", which has no adapter");
			}
			if (gateway.developmentOnly() && !DEVELOPMENT_ENVIRONMENTS.contains(environment)) {
				throw new IllegalStateException("Gateway " + gatewayId + " is for local development and tests only, "
						+ "but market " + code + " routes to it in environment " + environment);
			}
		}));
	}

	/** The gateway that handles {@code method} in the market with this code, if the market offers it. */
	public Optional<PaymentGateway> route(String marketCode, String method) {
		return Optional.ofNullable(this.properties.markets().get(marketCode))
			.map(market -> market.methods().get(method))
			.map(this.gateways::get);
	}

	/** The gateway with this ID, if the market with this code routes any method to it. */
	public Optional<PaymentGateway> enabledGateway(String marketCode, String gatewayId) {
		return Optional.ofNullable(this.properties.markets().get(marketCode))
			.filter(market -> market.methods().containsValue(gatewayId))
			.map(market -> this.gateways.get(gatewayId));
	}

	/** The gateway with this ID, whatever routes to it today (an attempt keeps its gateway). */
	public Optional<PaymentGateway> gateway(String gatewayId) {
		return Optional.ofNullable(this.gateways.get(gatewayId));
	}

	/** The code of the configured market with this ID, if payments are configured for it. */
	public Optional<String> marketCode(UUID marketId) {
		return this.properties.markets()
			.keySet()
			.stream()
			.filter(code -> this.markets.findMarketId(code).filter(marketId::equals).isPresent())
			.findFirst();
	}

}
