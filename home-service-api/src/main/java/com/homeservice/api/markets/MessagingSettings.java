package com.homeservice.api.markets;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code messaging} section (markets.yaml MessagingSettingsContent). Modelled so versions read
 * back as the contract says; writes are refused until its validation is built (P1.Y1-2b).
 */
public record MessagingSettings(String section, List<MessagingSender> senders) implements MarketSettingsContent {

	/** AdminMessagingSender: a business's sender identity, never a person's. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record MessagingSender(Channel channel, String adapter, @Nullable String senderId, Boolean enabled,
			SecretReference credentials) {

	}

	public enum Channel {

		SMS, WHATSAPP, TELEGRAM, EMAIL, PUSH

	}

}
