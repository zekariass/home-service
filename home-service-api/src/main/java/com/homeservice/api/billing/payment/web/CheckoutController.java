package com.homeservice.api.billing.payment.web;

import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.billing.CheckoutService;
import com.homeservice.api.billing.PaymentAttemptRequest;
import com.homeservice.api.billing.payment.web.CheckoutRequests.CustomerPaymentAttemptInput;
import com.homeservice.api.billing.payment.web.CheckoutResponses.CheckoutResponse;
import com.homeservice.api.billing.payment.web.CheckoutResponses.PaymentAttemptProgressResponse;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.client.ClientAddresses;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The signed-in payer's checkout (contract {@code getMyInvoiceCheckout}, {@code startMyPaymentAttempt},
 * {@code getMyPaymentAttempt}, {@code recordMyPaymentAttemptReturn}). Customers only, in the market of
 * their token: staff and provider tokens are answered with 403, another customer's invoice or attempt
 * with 404. {@code X-Client-IP} is accepted from the website's server and not needed here: these
 * operations are limited per customer.
 */
@RestController
class CheckoutController {

	static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private final CheckoutService checkout;

	private final CurrencyDefinitions currencies;

	CheckoutController(CheckoutService checkout, CurrencyDefinitions currencies) {
		this.checkout = checkout;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/invoices/{invoiceId}/checkout")
	CheckoutResponse getCheckout(@PathVariable UUID invoiceId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		return CheckoutResponse.from(this.checkout.checkout(invoiceId, customer()), this.currencies);
	}

	@PostMapping("/api/v1/invoices/{invoiceId}/payment-attempts")
	@ResponseStatus(HttpStatus.CREATED)
	PaymentAttemptProgressResponse startAttempt(@PathVariable UUID invoiceId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp,
			@RequestHeader("Idempotency-Key") String idempotencyKey,
			@Valid @RequestBody CustomerPaymentAttemptInput input) {
		UUID customer = customer();
		requireIdempotencyKey(idempotencyKey);
		PaymentAttemptRequest request = input.toRequest(this.currencies);
		return PaymentAttemptProgressResponse
			.from(this.checkout.startAttempt(invoiceId, customer, idempotencyKey, request), this.currencies);
	}

	@GetMapping("/api/v1/payment-attempts/{attemptId}")
	PaymentAttemptProgressResponse getAttempt(@PathVariable UUID attemptId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		return PaymentAttemptProgressResponse.from(this.checkout.attempt(attemptId, customer()), this.currencies);
	}

	@PostMapping("/api/v1/payment-attempts/{attemptId}/return")
	PaymentAttemptProgressResponse recordReturn(@PathVariable UUID attemptId,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		return PaymentAttemptProgressResponse.from(this.checkout.recordReturn(attemptId, customer()), this.currencies);
	}

	/** The signed-in customer, acting in the market of their token. */
	private static UUID customer() {
		AuthenticatedUser user = CurrentUser.require();
		if (user.type() != PrincipalType.CUSTOMER || MarketScope.current().isEmpty()) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	static void requireIdempotencyKey(String idempotencyKey) {
		if (!IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
			throw new BadCheckoutRequestException("The Idempotency-Key header is not valid.");
		}
	}

}
