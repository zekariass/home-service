package com.homeservice.api.markets;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The adapters and secrets a section's content names (markets.yaml AdminSettingsReference), with
 * their JSON pointers into the content. Never a secret's value: the content holds only names.
 * <p>
 * OPEN-QUESTION: P1.Y1-2a, references[].available, https://github.com/zekariass/home-service/pull/124 (markets.yaml SECRETS). The cell has no secrets-manager port yet,
 * and its adapter list ({@link IntegrationAdapters}) is provisional configuration until the adapter
 * SPI exists, so every reference is reported as not available (fail closed): nothing is shown as
 * present that was not checked. The Market Pack items that need
 * them (PAYMENT_METHODS_ROUTED, PAYOUT_CHANNELS_ROUTED, MESSAGING_SENDERS_CONFIGURED) fail closed
 * likewise.
 */
final class MarketSettingsReferences {

	private MarketSettingsReferences() {
	}

	static List<MarketSettingsView.Reference> of(MarketSettingsContent content) {
		List<MarketSettingsView.Reference> references = new ArrayList<>();
		switch (content) {
			case PaymentsSettings payments -> {
				for (int i = 0; i < payments.gateways().size(); i++) {
					PaymentsSettings.PaymentGateway gateway = payments.gateways().get(i);
					String at = "/gateways/" + i;
					adapter(references, at + "/adapter", gateway.adapter());
					secret(references, at + "/credentials", gateway.credentials());
					secret(references, at + "/webhookSigningSecret", gateway.webhookSigningSecret());
				}
			}
			case PayoutsSettings payouts -> {
				for (int i = 0; i < payouts.channels().size(); i++) {
					PayoutsSettings.PayoutChannel channel = payouts.channels().get(i);
					String at = "/channels/" + i;
					adapter(references, at + "/adapter", channel.adapter());
					secret(references, at + "/credentials", channel.credentials());
				}
			}
			case MessagingSettings messaging -> {
				for (int i = 0; i < messaging.senders().size(); i++) {
					MessagingSettings.MessagingSender sender = messaging.senders().get(i);
					String at = "/senders/" + i;
					adapter(references, at + "/adapter", sender.adapter());
					secret(references, at + "/credentials", sender.credentials());
				}
			}
			default -> {
				// The other sections name no adapter or secret.
			}
		}
		return references;
	}

	private static void adapter(List<MarketSettingsView.Reference> references, String pointer, String adapter) {
		references.add(new MarketSettingsView.Reference(pointer, MarketSettingsView.Kind.ADAPTER, adapter, false));
	}

	private static void secret(List<MarketSettingsView.Reference> references, String pointer,
			@Nullable SecretReference secret) {
		if (secret != null) {
			String name = (secret.keyId() != null) ? secret.secretName() + "#" + secret.keyId() : secret.secretName();
			references.add(new MarketSettingsView.Reference(pointer, MarketSettingsView.Kind.SECRET, name, false));
		}
	}

}
