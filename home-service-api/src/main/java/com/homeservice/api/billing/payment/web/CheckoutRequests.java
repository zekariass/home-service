package com.homeservice.api.billing.payment.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.PaymentAttemptRequest;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The request records of the checkout and payment-link endpoints (contract {@code billing.yaml}).
 * None of them is ever logged: they hold a token or a phone number.
 */
final class CheckoutRequests {

	static final String TOKEN = "^[A-Za-z0-9_-]{43,128}$";

	static final String METHOD = "^[a-z0-9][a-z0-9-]{0,39}$";

	private CheckoutRequests() {
	}

	/** Contract schema {@code CustomerPaymentAttemptInput}. */
	record CustomerPaymentAttemptInput(@NotNull @Pattern(regexp = METHOD) String method,
			@NotNull MoneyAmount expectedAmount, @Nullable String phoneNumber,
			@Nullable Boolean acknowledgeEarlierAttemptAwaiting) {

		PaymentAttemptRequest toRequest(CurrencyDefinitions currencies) {
			return attemptRequest(this.method, this.expectedAmount, this.phoneNumber,
					this.acknowledgeEarlierAttemptAwaiting, currencies);
		}

		@Override
		public String toString() {
			return "CustomerPaymentAttemptInput[method=" + this.method + "]";
		}

	}

	/** Contract schema {@code PaymentLinkTokenInput}. */
	record PaymentLinkTokenInput(@NotNull @Pattern(regexp = TOKEN) String token) {

		@Override
		public String toString() {
			return "PaymentLinkTokenInput[(hidden)]";
		}

	}

	/** Contract schema {@code PaymentLinkAttemptInput}. */
	record PaymentLinkAttemptInput(@NotNull @Pattern(regexp = TOKEN) String token,
			@NotNull @Pattern(regexp = METHOD) String method, @NotNull MoneyAmount expectedAmount,
			@Nullable String phoneNumber, @Nullable Boolean acknowledgeEarlierAttemptAwaiting) {

		PaymentAttemptRequest toRequest(CurrencyDefinitions currencies) {
			return attemptRequest(this.method, this.expectedAmount, this.phoneNumber,
					this.acknowledgeEarlierAttemptAwaiting, currencies);
		}

		@Override
		public String toString() {
			return "PaymentLinkAttemptInput[method=" + this.method + "]";
		}

	}

	/**
	 * The request, with the expected amount read at its currency's precision.
	 * @throws BadCheckoutRequestException (400) for an unknown currency, or an amount with more decimal
	 * places than its currency has; checked before any lookup
	 */
	private static PaymentAttemptRequest attemptRequest(String method, MoneyAmount expectedAmount,
			@Nullable String phoneNumber, @Nullable Boolean acknowledged, CurrencyDefinitions currencies) {
		CurrencyDefinition currency = currencies.find(expectedAmount.currency())
			.orElseThrow(() -> new BadCheckoutRequestException("The expected amount's currency is not known."));
		Money amount;
		try {
			amount = expectedAmount.toMoney(currency);
		}
		catch (ArithmeticException tooPrecise) {
			throw new BadCheckoutRequestException("The expected amount has more decimal places than its currency.");
		}
		return new PaymentAttemptRequest(method, amount, phoneNumber, Boolean.TRUE.equals(acknowledged));
	}

}
