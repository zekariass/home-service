package com.homeservice.api.billing.payment.web;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.billing.payment.PaymentGatewayRouter;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.billing.payment.gateway.VerifiedWebhook;
import com.homeservice.api.billing.payment.gateway.WebhookRequest;
import com.homeservice.api.shared.inbox.InboundWebhook;
import com.homeservice.api.shared.inbox.WebhookInbox;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * Receives payment gateways' webhooks (contract {@code billing.yaml}, Design §10.1 step 5, §15.8).
 * Public: a gateway sends no access token; the signature proves the request. The path names the
 * gateway and the market, whose signing secret must verify the request.
 * <ol>
 * <li>The market must exist and route a payment method to the gateway (404 otherwise).</li>
 * <li>The adapter checks the signature over the raw body and that the signed timestamp is within
 * {@code home-service.payments.webhook-tolerance} (401 otherwise: nothing is stored).</li>
 * <li>The webhook is stored in the inbox with the gateway's event ID, redacted, and answered 204 at
 * once. A redelivery (same event ID) is stored once and answered 204 too. Processing happens later
 * ({@code GatewayWebhookHandler}).</li>
 * </ol>
 */
@RestController
class PaymentWebhookController {

	private static final Pattern GATEWAY = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final PaymentGatewayRouter router;

	private final MarketLookup markets;

	private final WebhookInbox inbox;

	private final PaymentProperties properties;

	private final Clock clock;

	PaymentWebhookController(PaymentGatewayRouter router, MarketLookup markets, WebhookInbox inbox,
			PaymentProperties properties, Clock clock) {
		this.router = router;
		this.markets = markets;
		this.inbox = inbox;
		this.properties = properties;
		this.clock = clock;
	}

	@PostMapping(path = "/api/v1/payments/webhooks/{gateway}/{marketCode}",
			consumes = MediaType.APPLICATION_JSON_VALUE)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void receiveWebhook(@PathVariable String gateway, @PathVariable String marketCode,
			@RequestHeader HttpHeaders headers, @RequestBody byte[] body) {
		if (!GATEWAY.matcher(gateway).matches() || !MARKET_CODE.matcher(marketCode).matches()) {
			throw new WebhookEndpointNotFoundException();
		}
		UUID marketId = this.markets.findMarketId(marketCode).orElseThrow(WebhookEndpointNotFoundException::new);
		PaymentGateway adapter = this.router.enabledGateway(marketCode, gateway)
			.orElseThrow(WebhookEndpointNotFoundException::new);
		VerifiedWebhook verified = adapter.verifyWebhook(new WebhookRequest(marketCode, firstValues(headers), body,
				this.clock.instant(), this.properties.webhookTolerance()));
		this.inbox.store(new InboundWebhook(adapter.id(), verified.externalEventId(), verified.headers(),
				new String(body, StandardCharsets.UTF_8), marketId));
	}

	private static Map<String, String> firstValues(HttpHeaders headers) {
		Map<String, String> values = new TreeMap<>();
		headers.forEach((name, list) -> {
			if (!list.isEmpty()) {
				values.put(name.toLowerCase(Locale.ROOT), list.getFirst());
			}
		});
		return values;
	}

}
