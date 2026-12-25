package com.homeservice.api.billing;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One payment method of a market, from its configuration (Design §10.2, §10.3, §10.5; contract
 * {@code PaymentMethod}). The gateway that handles it is not part of it.
 * @param names one per language the configuration has for it, in configuration order
 * @param customerActionTimeout the customer's countdown, for {@code APPROVE_ON_PHONE} methods
 * @param minimumAmount the smallest amount it takes, in the market's currency, if the market sets one
 * @param maximumAmount the largest amount it takes, in the market's currency, if the market sets one
 */
public record PaymentMethodView(String code, PaymentMethodGroup group, List<Name> names, @Nullable URI iconUrl,
		PaymentCustomerAction customerAction, boolean requiresPhoneNumber, @Nullable Duration customerActionTimeout,
		@Nullable Money minimumAmount, @Nullable Money maximumAmount) {

	public PaymentMethodView {
		names = List.copyOf(names);
	}

	/** A method's name in one language. */
	public record Name(String language, String name) {

	}

}
