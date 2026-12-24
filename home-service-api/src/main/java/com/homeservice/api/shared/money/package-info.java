/**
 * Money and currencies (Design §10.6, §15.3). Published to every module as the {@code money}
 * named interface.
 * <ul>
 * <li>{@link com.homeservice.api.shared.money.Money}: an exact amount ({@code BigDecimal}, never
 * floating point) and an ISO 4217 currency code. Arithmetic is exact; rounding only happens when
 * asked for, through a {@link com.homeservice.api.shared.money.MoneyRounding}.</li>
 * <li>{@link com.homeservice.api.shared.money.CurrencyDefinition}: a currency's code and
 * exponent (decimal places), as configured in the markets module's currency table. The exponent
 * is never hardcoded and never taken from {@code java.util.Currency}.</li>
 * <li>{@link com.homeservice.api.shared.money.CurrencyDefinitions}: looks up a currency's
 * definition. The markets module implements it, so this package does not depend on markets.</li>
 * <li>{@link com.homeservice.api.shared.money.MoneyAmount}: money as it crosses the API, the
 * amount as a string at the currency's exponent. Request and response records use it, never
 * {@code Money}.</li>
 * </ul>
 */
@NamedInterface("money")
@NullMarked
package com.homeservice.api.shared.money;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
