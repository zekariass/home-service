package com.homeservice.api.billing.payment.gateway;

/**
 * A gateway call failed. {@link #definitive()} says whether the gateway refused the request (it will
 * not start this payment) or the outcome is unknown (timeout, connection error, 5xx), in which case
 * the payment may exist at the gateway and a retry must use the same idempotency key. The message
 * and {@link #code()} never carry personal data.
 */
public class GatewayException extends RuntimeException {

	private final boolean definitive;

	private final String code;

	public GatewayException(String message, boolean definitive, String code) {
		super(message);
		this.definitive = definitive;
		this.code = code;
	}

	public GatewayException(String message, boolean definitive, String code, Throwable cause) {
		super(message, cause);
		this.definitive = definitive;
		this.code = code;
	}

	/** Whether the gateway refused; {@code false} when the outcome is unknown. */
	public boolean definitive() {
		return this.definitive;
	}

	/** A short code for the failure, for example {@code declined} or {@code timeout}. */
	public String code() {
		return this.code;
	}

}
