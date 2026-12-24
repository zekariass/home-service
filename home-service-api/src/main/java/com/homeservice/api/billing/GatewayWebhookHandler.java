package com.homeservice.api.billing;

import com.homeservice.api.billing.payment.gateway.GatewayWebhookEvent;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.shared.inbox.WebhookHandler;
import com.homeservice.api.shared.inbox.WebhookMessage;

/**
 * Processes one gateway's stored webhooks (source: the gateway's ID). It reads the event and asks
 * for a server-side verify call of the attempt it is about; it never takes the event's claimed
 * outcome as proof, and makes no outside call itself (it runs inside the inbox transaction). So a
 * duplicate, late or out-of-order event only causes one more verify call, whose answer is the
 * gateway's current state. An event about no attempt of this market is ignored.
 */
final class GatewayWebhookHandler implements WebhookHandler {

	private final PaymentGateway gateway;

	private final PaymentService payments;

	GatewayWebhookHandler(PaymentGateway gateway, PaymentService payments) {
		this.gateway = gateway;
		this.payments = payments;
	}

	@Override
	public String source() {
		return this.gateway.id();
	}

	@Override
	public void handle(WebhookMessage message) {
		GatewayWebhookEvent event = this.gateway.parseWebhook(message.payload());
		if (event.merchantReference() != null) {
			this.payments.webhookReceived(event.merchantReference(), this.gateway.id());
		}
	}

}
