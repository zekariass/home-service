package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * What a stored webhook is about. Its claimed outcome is not used as proof: the payment core
 * verifies the payment server-side before it changes anything.
 *
 * @param externalEventId the gateway's ID for the event
 * @param type the gateway's event type, for example {@code payment.succeeded}
 * @param merchantReference our reference (the attempt's ID), if the event is about a payment and
 * carries a reference that is a UUID
 */
public record GatewayWebhookEvent(String externalEventId, String type, @Nullable UUID merchantReference) {

	public GatewayWebhookEvent {
		Objects.requireNonNull(externalEventId, "externalEventId");
		Objects.requireNonNull(type, "type");
	}

}
