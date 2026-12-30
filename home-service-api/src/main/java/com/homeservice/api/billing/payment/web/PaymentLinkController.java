package com.homeservice.api.billing.payment.web;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.billing.PaymentAttemptRequest;
import com.homeservice.api.billing.PaymentLinkAccess;
import com.homeservice.api.billing.PaymentLinkService;
import com.homeservice.api.billing.payment.web.CheckoutRequests.PaymentLinkAttemptInput;
import com.homeservice.api.billing.payment.web.CheckoutRequests.PaymentLinkTokenInput;
import com.homeservice.api.billing.payment.web.CheckoutResponses.PaymentAttemptProgressResponse;
import com.homeservice.api.billing.payment.web.CheckoutResponses.PaymentLinkCheckoutResponse;
import com.homeservice.api.shared.client.ClientAddresses;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The payment-link operations (contract {@code getPaymentLinkCheckout}, {@code startPaymentLinkAttempt},
 * {@code getPaymentLinkAttempt}, {@code recordPaymentLinkAttemptReturn}): public, the token in the
 * request body is the credential, and it names the invoice and the market. Order of checks: 400 (the
 * body and the token, by Bean Validation, before any lookup); 429 and 404 ({@link PaymentLinkService#resolve});
 * then, in the link's market, entered here before any transaction, 410 and the operation's own checks.
 * The token is never logged.
 */
@RestController
class PaymentLinkController {

	private final PaymentLinkService links;

	private final ClientAddresses clientAddresses;

	private final CurrencyDefinitions currencies;

	PaymentLinkController(PaymentLinkService links, ClientAddresses clientAddresses, CurrencyDefinitions currencies) {
		this.links = links;
		this.clientAddresses = clientAddresses;
		this.currencies = currencies;
	}

	@PostMapping("/api/v1/payment-links/checkout")
	PaymentLinkCheckoutResponse getCheckout(
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp,
			@Valid @RequestBody PaymentLinkTokenInput input, HttpServletRequest request) {
		PaymentLinkAccess access = this.links.resolve(input.token(), this.clientAddresses.of(request, clientIp));
		return MarketScope.call(access.marketId(),
				() -> PaymentLinkCheckoutResponse.from(this.links.checkout(access), this.currencies));
	}

	@PostMapping("/api/v1/payment-links/attempts")
	@ResponseStatus(HttpStatus.CREATED)
	PaymentAttemptProgressResponse startAttempt(
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody PaymentLinkAttemptInput input,
			HttpServletRequest request) {
		CheckoutController.requireIdempotencyKey(idempotencyKey);
		PaymentAttemptRequest attempt = input.toRequest(this.currencies);
		PaymentLinkAccess access = this.links.resolve(input.token(), this.clientAddresses.of(request, clientIp));
		return MarketScope.call(access.marketId(), () -> PaymentAttemptProgressResponse
			.from(this.links.startAttempt(access, idempotencyKey, attempt), this.currencies));
	}

	@PostMapping("/api/v1/payment-links/attempts/{attemptId}/status")
	PaymentAttemptProgressResponse getAttempt(@PathVariable UUID attemptId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp,
			@Valid @RequestBody PaymentLinkTokenInput input, HttpServletRequest request) {
		PaymentLinkAccess access = this.links.resolve(input.token(), this.clientAddresses.of(request, clientIp));
		return MarketScope.call(access.marketId(),
				() -> PaymentAttemptProgressResponse.from(this.links.attempt(access, attemptId), this.currencies));
	}

	@PostMapping("/api/v1/payment-links/attempts/{attemptId}/return")
	PaymentAttemptProgressResponse recordReturn(@PathVariable UUID attemptId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp,
			@Valid @RequestBody PaymentLinkTokenInput input, HttpServletRequest request) {
		PaymentLinkAccess access = this.links.resolve(input.token(), this.clientAddresses.of(request, clientIp));
		return MarketScope.call(access.marketId(),
				() -> PaymentAttemptProgressResponse.from(this.links.recordReturn(access, attemptId), this.currencies));
	}

}
