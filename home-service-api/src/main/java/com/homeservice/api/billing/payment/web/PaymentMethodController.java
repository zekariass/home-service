package com.homeservice.api.billing.payment.web;

import java.util.regex.Pattern;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.billing.CheckoutService;
import com.homeservice.api.billing.payment.web.CheckoutResponses.PaymentMethodListResponse;
import com.homeservice.api.billing.payment.web.CheckoutResponses.PaymentMethodResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Public: the payment methods an active market offers, from its configuration (contract
 * {@code listMarketPaymentMethods}). No personal data.
 */
@RestController
class PaymentMethodController {

	/** Contract parameter {@code MarketCode}: ISO 3166-1 alpha-2. */
	static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	private final CheckoutService checkout;

	private final CurrencyDefinitions currencies;

	PaymentMethodController(CheckoutService checkout, CurrencyDefinitions currencies) {
		this.checkout = checkout;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/markets/{code}/payment-methods")
	PaymentMethodListResponse listMethods(@PathVariable String code) {
		if (!MARKET_CODE.matcher(code).matches()) {
			throw new BadCheckoutRequestException("The market code is not valid.");
		}
		return new PaymentMethodListResponse(this.checkout.methods(code)
			.stream()
			.map(method -> PaymentMethodResponse.from(method, this.currencies))
			.toList());
	}

}
