package com.homeservice.api.communications.channel;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.NotificationChannel;

/**
 * One message for a {@link ChannelAdapter}.
 *
 * @param idempotencyKey the delivery's ID: the same on every attempt of the delivery, so a provider
 *     that deduplicates drops a repeat
 * @param channel the channel
 * @param address the recipient's address on the channel (personal data)
 * @param subject the subject line, push title or inbox title, if the channel has one
 * @param body the text (may contain personal data)
 * @param languageCode the text's language
 */
public record OutboundMessage(UUID idempotencyKey, NotificationChannel channel, String address,
		@Nullable String subject, String body, String languageCode) {

	public OutboundMessage {
		Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		Objects.requireNonNull(channel, "channel");
		Objects.requireNonNull(address, "address");
		Objects.requireNonNull(body, "body");
		Objects.requireNonNull(languageCode, "languageCode");
	}

	/** Hides the address and the text, which are personal data, so a log line cannot leak them. */
	@Override
	public String toString() {
		return "OutboundMessage[idempotencyKey=" + idempotencyKey + ", channel=" + channel + ", languageCode="
				+ languageCode + "]";
	}

}
