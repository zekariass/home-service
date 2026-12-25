package com.homeservice.api.billing.payment.gateway;

import java.time.Duration;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.PaymentFailureReason;

/**
 * A payment gateway adapter (Design §10.2): the common interface every gateway implements, so the
 * payment core never depends on one gateway. Register an implementation as a Spring bean; the
 * routing ({@code PaymentGatewayRouter}) selects it per market and payment method from
 * configuration. The fake adapter ({@code FakePaymentGateway}) is for development and tests; the
 * Chapa adapter follows in P1.D2.
 * <p>
 * <b>No outside call inside a long transaction.</b> The payment core calls {@link #createPayment}
 * and {@link #verify} only after committing the attempt (the dispatch record) and outside any
 * transaction. Give the HTTP client a timeout.
 * <p>
 * <b>Credentials</b> are per market and environment, from the secrets manager, never in the database
 * or the code (Design §10.2, §15.6). Methods name the market by its code, so an adapter picks the
 * market's credentials.
 * <p>
 * Payout and settlement-report operations (Design §10.2) are added with payouts (P1.F2) and
 * reconciliation (P1.D4).
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 8): gateway fees are not posted. Their
 * source is the settlement reports (P1.D4), and whether they are absorbed or passed on is left open
 * by Design §10.2.
 */
public interface PaymentGateway {

	/** The gateway's ID in configuration and as the webhook source, for example {@code chapa}. */
	String id();

	/**
	 * Starts a payment at the gateway. Must be idempotent per {@link GatewayPaymentRequest#idempotencyKey()}:
	 * a second call with the same key returns the first call's payment and never starts a second
	 * charge. A gateway that does not deduplicate by key must look the merchant reference up first.
	 * @throws GatewayException when the gateway refused ({@link GatewayException#definitive()}) or the
	 * outcome is unknown (timeout, 5xx)
	 */
	GatewayCheckout createPayment(GatewayPaymentRequest request);

	/**
	 * The longest {@link #createPayment} may take before the adapter gives up with a
	 * {@link GatewayException} whose outcome is unknown: the adapter's connect plus read timeout,
	 * retries included. Must be shorter than {@code home-service.payments.checkout.request-lease}
	 * ({@code PaymentGatewayRouter} refuses to start otherwise): while the call runs, a retry with the
	 * same Idempotency-Key is answered "still being handled", and once the lease is over it may ask
	 * the gateway again, which is safe (same gateway idempotency key) but should not race the first
	 * call. Real adapters set it with their HTTP client's timeouts (P1.D2).
	 */
	Duration callTimeout();

	/**
	 * Asks the gateway, server-side, for the payment's current state. Never changes it. The only
	 * proof of a payment's outcome, with the signed webhook (Design §10.1 step 5).
	 * @throws GatewayException when the gateway does not answer
	 */
	GatewayVerification verify(GatewayPaymentLookup lookup);

	/**
	 * Checks an inbound webhook before it is stored: its signature over the raw body with the
	 * market's signing secret, and that its signed timestamp is within the tolerance (replay
	 * protection). Returns the gateway's own ID for the event and the headers worth keeping.
	 * @throws WebhookRejectedException if the signature or timestamp is wrong or missing
	 * @throws MalformedWebhookException if the body has no event ID
	 */
	VerifiedWebhook verifyWebhook(WebhookRequest request);

	/**
	 * Reads a stored (redacted) webhook payload back.
	 * @throws MalformedWebhookException if it cannot be read
	 */
	GatewayWebhookEvent parseWebhook(String payload);

	/**
	 * The payload to store: sensitive fields (payer names, phone numbers, card details, account
	 * numbers) masked, everything {@link #parseWebhook} needs kept, and every other value unchanged
	 * (Design §10.10). Redact with {@link WebhookPayloads#redact}, which keeps numbers exactly: a plain
	 * JSON mapper would store {@code 1250.10} as {@code 1250.1}.
	 */
	String redactWebhookPayload(String payload);

	/**
	 * The category of one of the gateway's failure codes, for the customer's message (Design §10.5).
	 * An adapter maps the codes it knows; anything else is {@link PaymentFailureReason#OTHER}.
	 */
	default PaymentFailureReason failureReason(@Nullable String failureCode) {
		return PaymentFailureReason.OTHER;
	}

	/** Whether the adapter may only run in local development and tests. */
	default boolean developmentOnly() {
		return false;
	}

	/** Whether {@link #refund} is supported for this gateway. */
	default boolean supportsRefunds() {
		return false;
	}

	/**
	 * Refunds a payment through the gateway, where it supports refunds (Design §10.7). An interface
	 * hook only: the refund flow and its policy are not built yet (open question).
	 * @throws GatewayOperationNotSupportedException if the gateway has no automated refunds
	 */
	default GatewayRefundResult refund(GatewayRefundRequest request) {
		throw new GatewayOperationNotSupportedException(id(), "refund");
	}

}
