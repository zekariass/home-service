package com.homeservice.api.billing;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A request to start a payment attempt from a checkout (contract {@code CustomerPaymentAttemptInput},
 * {@code PaymentLinkAttemptInput}).
 * @param method a payment method code of the market
 * @param expectedAmount the {@code amountToPay} the customer was shown
 * @param phoneNumber the number to prompt, as the client sent it: passed to the gateway, never stored
 * or logged
 * @param acknowledgeEarlierAttemptAwaiting the customer saw the earlier-payment warning and went on
 */
public record PaymentAttemptRequest(String method, Money expectedAmount, @Nullable String phoneNumber,
		boolean acknowledgeEarlierAttemptAwaiting) {

	public PaymentAttemptRequest {
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(expectedAmount, "expectedAmount");
	}

	/** Without the phone number and the amount. */
	@Override
	public String toString() {
		return "PaymentAttemptRequest[method=" + this.method + ", acknowledged=" + this.acknowledgeEarlierAttemptAwaiting
				+ "]";
	}

}
