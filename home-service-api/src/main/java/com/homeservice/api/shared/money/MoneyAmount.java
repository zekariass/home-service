package com.homeservice.api.shared.money;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Money as it crosses the API boundary: the amount as a decimal string at exactly the currency's
 * exponent, and the currency code. For example {@code {"amount": "1250.00", "currency": "ETB"}}
 * and {@code {"amount": "85000", "currency": "UGX"}}. The contract schema is {@code MoneyAmount} in
 * {@code contracts/openapi/modules/shared.yaml}.
 * <p>
 * The amount is a string, not a JSON number, so no client parses it into a floating-point value
 * and the currency's scale survives (UGX never shows minor units, ETB always has two decimals).
 * Response records hold a {@code MoneyAmount}, never a {@link Money}.
 *
 * @param amount the amount, for example {@code "1250.00"}, with exactly the currency's exponent of
 * decimal places
 * @param currency the ISO 4217 code
 */
public record MoneyAmount(String amount, String currency) {

	private static final Pattern AMOUNT = Pattern.compile("-?\\d+(\\.\\d+)?");

	public MoneyAmount {
		Objects.requireNonNull(amount, "amount");
		Objects.requireNonNull(currency, "currency");
		if (!AMOUNT.matcher(amount).matches()) {
			throw new IllegalArgumentException("Not a plain decimal amount: " + amount);
		}
		if (!CurrencyDefinition.isValidCode(currency)) {
			throw new IllegalArgumentException("Currency code must be three upper-case letters (ISO 4217): " + currency);
		}
	}

	/**
	 * The wire form of an amount, at exactly the currency's exponent. Never rounds.
	 * @throws ArithmeticException if the amount has more decimal places than the currency allows;
	 * round it first
	 * @throws CurrencyMismatchException if the definition is for another currency
	 */
	public static MoneyAmount of(Money money, CurrencyDefinition currency) {
		return new MoneyAmount(money.toCurrencyPrecision(currency).amount().toPlainString(), money.currency());
	}

	/**
	 * The Money this wire form stands for, for example from a request body.
	 * @throws ArithmeticException if the amount has more decimal places than the currency allows
	 * @throws CurrencyMismatchException if the definition is for another currency
	 */
	public Money toMoney(CurrencyDefinition definition) {
		return Money.of(new BigDecimal(amount), currency).requireAligned(definition);
	}

}
