package com.homeservice.api.markets;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The integration adapters this cell carries, which a market's {@code payments}, {@code payouts}
 * and {@code messaging} sections may name (markets.yaml AdapterCode and AdminIntegrationAdapter):
 * {@code home-service.markets.integrations.adapters}. A code is unique in the cell, whatever its
 * kind. None by default, so staging and production accept no adapter until one is listed (fail
 * closed); the local and test profiles list the fake adapters.
 * <p>
 * PROVISIONAL (P1.Y1-2b): the list is declared in configuration. The contract's registration SPI,
 * through which billing, the ledger and communications report the adapters they implement, is a
 * Follow-up; it replaces this list without a change to the settings' validation.
 * @param adapters the adapters, each with its kind and, for MESSAGING, the channels it sends on
 */
@ConfigurationProperties("home-service.markets.integrations")
record IntegrationAdapters(List<Adapter> adapters) {

	private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	IntegrationAdapters {
		adapters = List.copyOf(Objects.requireNonNullElse(adapters, List.of()));
		Set<String> codes = new HashSet<>();
		for (Adapter adapter : adapters) {
			if (!codes.add(adapter.code())) {
				throw new IllegalArgumentException(
						"home-service.markets.integrations.adapters: two adapters have the code " + adapter.code());
			}
		}
	}

	Optional<Adapter> find(String code) {
		return this.adapters.stream().filter(adapter -> adapter.code().equals(code)).findFirst();
	}

	/** An adapter: its code, its kind and the messaging channels it sends on (MESSAGING only). */
	record Adapter(String code, Kind kind, List<MessagingSettings.Channel> channels) {

		Adapter {
			if (code == null || !CODE.matcher(code).matches()) {
				throw new IllegalArgumentException(
						"home-service.markets.integrations.adapters: '" + code + "' is not an adapter code");
			}
			Objects.requireNonNull(kind, "home-service.markets.integrations.adapters.*.kind");
			channels = List.copyOf(Objects.requireNonNullElse(channels, List.of()));
			if ((kind == Kind.MESSAGING) == channels.isEmpty()) {
				throw new IllegalArgumentException("home-service.markets.integrations.adapters: " + code
						+ " lists channels if and only if it is a MESSAGING adapter");
			}
		}

	}

	/** markets.yaml AdminIntegrationAdapter.kind. */
	enum Kind {

		PAYMENT_GATEWAY, PAYOUT_CHANNEL, MESSAGING

	}

}
