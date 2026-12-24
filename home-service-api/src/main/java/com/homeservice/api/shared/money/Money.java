package com.homeservice.api.shared.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * An exact amount of money in one currency (Design §10.6): a {@link BigDecimal} amount, never a
 * floating-point number, and an ISO 4217 currency code. Immutable.
 * <p>
 * <b>Arithmetic is exact.</b> {@link #plus}, {@link #minus}, {@link #negate} and
 * {@link #multipliedBy} never round, so their results can carry more decimal places than the
 * currency has (for example 15% of ETB 99.99 is ETB 14.9985). Amounts may be negative (refunds,
 * credit notes, ledger reversals). Combining two currencies throws {@link CurrencyMismatchException}.
 * <p>
 * <b>Rounding is always explicit.</b> {@link #round(MoneyRounding)} applies a rule that names the
 * rounding mode and either the currency's exponent or a customer-facing increment. Division only
 * exists with a rounding rule ({@link #dividedBy}).
 * <p>
 * <b>Precision follows the configured exponent.</b> Money holds only the currency code. Operations
 * that depend on the exponent take the {@link CurrencyDefinition} from {@link CurrencyDefinitions}
 * (configuration data), and check that its code matches: {@link #isAlignedTo},
 * {@link #toCurrencyPrecision} and {@link #toMinorUnits}. Use {@code toCurrencyPrecision} before
 * showing or sending an amount: UGX then never has minor units and ETB always has two decimals.
 * <p>
 * <b>Equality ignores scale.</b> {@code ETB 1.0} equals {@code ETB 1.00}, and both have the same
 * hash code: the scale of a {@code BigDecimal} is representation, not value, and the database
 * column returns amounts at its own scale. Use {@link #toCurrencyPrecision} when the
 * representation matters.
 * <p>
 * <b>Persistence.</b> Money is a JPA embeddable: two columns, {@code amount numeric(19,4)} and
 * {@code currency char(3)}. Name them per attribute with {@code @AttributeOverride}, for example
 * {@code price_amount} and {@code price_currency}. The column itself only guards its own limits: an
 * amount with more than 4 decimal places or more than 15 integer digits throws instead of being
 * rounded silently by PostgreSQL. It does <em>not</em> know the currency's exponent, so ETB 14.9985
 * or UGX 85000.5 would be stored as they are. Entities therefore accept money only through
 * mutators that call {@link #requireAligned} (after the caller has rounded with a
 * {@link MoneyRounding}). Loaded amounts have their trailing zeros removed.
 * <p>
 * <b>Never in an API response.</b> Money is not a wire format: serialised directly it would expose
 * its {@code isZero()}-style accessors and send the amount as a JSON number without the currency's
 * scale. Response records use {@link MoneyAmount} instead; {@code MoneyBoundaryTests} fails the build
 * when a {@code ..web..} type holds a Money.
 *
 * @param amount the exact amount
 * @param currency the ISO 4217 alphabetic code, three upper-case letters
 */
@Embeddable
public record Money(
		@Convert(converter = MoneyAmountConverter.class) @Column(name = "amount", precision = 19, scale = 4) BigDecimal amount,
		@JdbcTypeCode(SqlTypes.CHAR) @Column(name = "currency", length = 3) String currency) {

	public Money {
		Objects.requireNonNull(amount, "amount");
		Objects.requireNonNull(currency, "currency");
		if (!CurrencyDefinition.isValidCode(currency)) {
			throw new IllegalArgumentException("Currency code must be three upper-case letters (ISO 4217): " + currency);
		}
	}

	/** An exact amount. */
	public static Money of(BigDecimal amount, String currency) {
		return new Money(amount, currency);
	}

	/**
	 * An exact amount written as a decimal string, for example {@code Money.of("1250.00", "ETB")}.
	 * There is deliberately no {@code double} overload.
	 */
	public static Money of(String amount, String currency) {
		return new Money(new BigDecimal(amount), currency);
	}

	/** Zero in the given currency. */
	public static Money zero(String currency) {
		return new Money(BigDecimal.ZERO, currency);
	}

	/**
	 * An amount given in minor units of the currency, for example 125000 for ETB 1250.00 and 85000
	 * for UGX 85000.
	 */
	public static Money ofMinorUnits(long minorUnits, CurrencyDefinition currency) {
		return new Money(BigDecimal.valueOf(minorUnits, currency.exponent()), currency.code());
	}

	public Money plus(Money other) {
		requireSameCurrency(other.currency);
		return new Money(amount.add(other.amount), currency);
	}

	public Money minus(Money other) {
		requireSameCurrency(other.currency);
		return new Money(amount.subtract(other.amount), currency);
	}

	public Money negate() {
		return new Money(amount.negate(), currency);
	}

	public Money abs() {
		return new Money(amount.abs(), currency);
	}

	/** The exact product, for example a quantity or a rate. Never rounds. */
	public Money multipliedBy(BigDecimal factor) {
		return new Money(amount.multiply(factor), currency);
	}

	/** The exact product with a whole number, for example a quantity. Never rounds. */
	public Money multipliedBy(long factor) {
		return multipliedBy(BigDecimal.valueOf(factor));
	}

	/**
	 * Divides and rounds the quotient once with the given rule, for example a monthly amount split
	 * into four weekly ones. Splitting a total into parts that must add up to it exactly needs an
	 * allocation rule, which is not provided here.
	 * @throws ArithmeticException if the divisor is zero
	 */
	public Money dividedBy(BigDecimal divisor, MoneyRounding rounding) {
		requireSameCurrency(rounding.currency().code());
		return new Money(rounding.divide(amount, divisor), currency);
	}

	/** Rounds with an explicit rule. The result's scale is the currency's exponent. */
	public Money round(MoneyRounding rounding) {
		requireSameCurrency(rounding.currency().code());
		return new Money(rounding.apply(amount), currency);
	}

	/**
	 * Whether the amount needs no more decimal places than the currency's exponent, for example
	 * ETB 12.50 and UGX 85000.00 are aligned, ETB 12.505 and UGX 85000.5 are not.
	 */
	public boolean isAlignedTo(CurrencyDefinition definition) {
		requireSameCurrency(definition.code());
		return amount.stripTrailingZeros().scale() <= definition.exponent();
	}

	/**
	 * Returns this amount if it needs no more decimal places than the currency's exponent, for
	 * example before an entity stores it. Never rounds.
	 * @throws ArithmeticException if the amount has more decimal places than the currency allows;
	 * round it first with a {@link MoneyRounding}
	 * @throws CurrencyMismatchException if the definition is for another currency
	 */
	public Money requireAligned(CurrencyDefinition definition) {
		if (!isAlignedTo(definition)) {
			throw new ArithmeticException(this + " has more decimal places than " + definition.code() + " allows ("
					+ definition.exponent() + "); round it first");
		}
		return this;
	}

	/**
	 * The same amount expressed at exactly the currency's exponent, for example ETB 1250 becomes
	 * {@code 1250.00} and UGX 85000.00 becomes {@code 85000}. Never rounds.
	 * @throws ArithmeticException if the amount has more decimal places than the currency allows;
	 * round it first
	 */
	public Money toCurrencyPrecision(CurrencyDefinition definition) {
		requireAligned(definition);
		return new Money(amount.setScale(definition.exponent(), RoundingMode.UNNECESSARY), currency);
	}

	/**
	 * The amount in minor units, for example 125000 for ETB 1250.00 and 85000 for UGX 85000.
	 * @throws ArithmeticException if the amount is not aligned to the currency's exponent, or does
	 * not fit in a {@code long}
	 */
	public long toMinorUnits(CurrencyDefinition definition) {
		requireAligned(definition);
		return amount.movePointRight(definition.exponent()).longValueExact();
	}

	public int signum() {
		return amount.signum();
	}

	public boolean isZero() {
		return amount.signum() == 0;
	}

	public boolean isPositive() {
		return amount.signum() > 0;
	}

	public boolean isNegative() {
		return amount.signum() < 0;
	}

	/**
	 * Compares two amounts of the same currency by value.
	 * @throws CurrencyMismatchException if the currencies differ
	 */
	public int compareTo(Money other) {
		requireSameCurrency(other.currency);
		return amount.compareTo(other.amount);
	}

	public boolean isGreaterThan(Money other) {
		return compareTo(other) > 0;
	}

	public boolean isLessThan(Money other) {
		return compareTo(other) < 0;
	}

	/** Equal when the currencies are the same and the amounts are numerically equal (scale ignored). */
	@Override
	public boolean equals(Object other) {
		return other instanceof Money money && currency.equals(money.currency) && amount.compareTo(money.amount) == 0;
	}

	@Override
	public int hashCode() {
		return Objects.hash(currency, amount.stripTrailingZeros());
	}

	/** For logs and debugging, for example {@code ETB 1250.00}. Not a customer-facing format. */
	@Override
	public String toString() {
		return currency + " " + amount.toPlainString();
	}


	private void requireSameCurrency(String otherCurrency) {
		if (!currency.equals(otherCurrency)) {
			throw new CurrencyMismatchException(currency, otherCurrency);
		}
	}

}
