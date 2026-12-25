package com.homeservice.api.billing.payment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * Selects the gateway for a market and payment method from configuration
 * ({@code home-service.payments.markets}, Design §10.2). Refuses to start when a market names a
 * gateway that has no adapter, or routes to a development-only adapter (the fake) unless the
 * {@code local} or {@code test} profile is active. The check uses the profiles, as
 * {@code IdentityConfiguration} does, not {@code home-service.environment}: that is a free-form name
 * written on configuration bundles (P0.20), which a promotion target may set to anything.
 * <p>
 * Routing and failover between gateways (Design §10.2: "if gateway A is down ... offer the same
 * method through gateway B") is not built: each method has one gateway (follow-up, Phase 1b).
 */
@Component
public class PaymentGatewayRouter {

	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	private final Map<String, PaymentGateway> gateways = new HashMap<>();

	private final PaymentProperties properties;

	private final MarketLookup markets;

	/** Market codes by ID, as found: market codes and IDs never change. */
	private final Map<UUID, String> marketCodes = new ConcurrentHashMap<>();

	PaymentGatewayRouter(List<PaymentGateway> adapters, PaymentProperties properties, MarketLookup markets,
			Environment environment) {
		for (PaymentGateway adapter : adapters) {
			if (this.gateways.put(adapter.id(), adapter) != null) {
				throw new IllegalStateException("Two payment gateway adapters have the ID " + adapter.id());
			}
		}
		this.properties = properties;
		this.markets = markets;
		for (PaymentGateway adapter : adapters) {
			if (adapter.callTimeout().compareTo(properties.checkout().requestLease()) >= 0) {
				throw new IllegalStateException("Gateway " + adapter.id() + " may take " + adapter.callTimeout()
						+ " to answer, not shorter than home-service.payments.checkout.request-lease ("
						+ properties.checkout().requestLease() + ")");
			}
		}
		boolean development = environment.acceptsProfiles(DEVELOPMENT_PROFILES);
		properties.markets().forEach((code, market) -> market.methods().forEach((method, settings) -> {
			String gatewayId = settings.gateway();
			PaymentGateway gateway = this.gateways.get(gatewayId);
			if (gateway == null) {
				throw new IllegalStateException("home-service.payments.markets." + code + ".methods." + method
						+ " names gateway " + gatewayId + ", which has no adapter");
			}
			if (gateway.developmentOnly() && !development) {
				throw new IllegalStateException("Gateway " + gatewayId + " is for local development and tests only, "
						+ "but market " + code + " routes to it without the local or test profile (or with staging or prod)");
			}
		}));
	}

	/** The gateway that handles {@code method} in the market with this code, if the market offers it. */
	public Optional<PaymentGateway> route(String marketCode, String method) {
		return Optional.ofNullable(this.properties.markets().get(marketCode))
			.map(market -> market.methods().get(method))
			.map(settings -> this.gateways.get(settings.gateway()));
	}

	/** The gateway with this ID, if the market with this code routes any method to it. */
	public Optional<PaymentGateway> enabledGateway(String marketCode, String gatewayId) {
		return Optional.ofNullable(this.properties.markets().get(marketCode))
			.filter(market -> market.methods().values().stream().anyMatch(method -> method.gateway().equals(gatewayId)))
			.map(market -> this.gateways.get(gatewayId));
	}

	/** The gateway with this ID, whatever routes to it today (an attempt keeps its gateway). */
	public Optional<PaymentGateway> gateway(String gatewayId) {
		return Optional.ofNullable(this.gateways.get(gatewayId));
	}

	/** The code of the configured market with this ID, if payments are configured for it. */
	public Optional<String> marketCode(UUID marketId) {
		String known = this.marketCodes.get(marketId);
		if (known != null) {
			return Optional.of(known);
		}
		Optional<String> found = this.properties.markets()
			.keySet()
			.stream()
			.filter(code -> this.markets.findMarketId(code).filter(marketId::equals).isPresent())
			.findFirst();
		found.ifPresent(code -> this.marketCodes.put(marketId, code));
		return found;
	}

}
