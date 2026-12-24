package com.homeservice.api.billing;

import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.shared.inbox.InboundWebhook;
import com.homeservice.api.shared.inbox.WebhookRedactor;

/** Masks a gateway's sensitive webhook fields before the inbox stores them (Design §10.10). */
final class GatewayWebhookRedactor implements WebhookRedactor {

	private final PaymentGateway gateway;

	GatewayWebhookRedactor(PaymentGateway gateway) {
		this.gateway = gateway;
	}

	@Override
	public String source() {
		return this.gateway.id();
	}

	@Override
	public InboundWebhook redact(InboundWebhook webhook) {
		return webhook.withPayload(this.gateway.redactWebhookPayload(webhook.payload()));
	}

}
