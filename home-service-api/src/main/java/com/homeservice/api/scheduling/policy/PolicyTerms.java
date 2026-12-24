package com.homeservice.api.scheduling.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * The building blocks the policy formats share: the money terms and the fixed set of charge
 * rules. Internal to the policy package; the format is documented on {@link PolicyKind}.
 */
final class PolicyTerms {

	private PolicyTerms() {
	}

	/**
	 * A policy's currency and its rounding rule for percentages.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, open question 2; Design
	 * §10.6): there is no market rounding configuration yet, so each policy states its own rounding
	 * mode and step as required content, and nothing in code picks a default.
	 *
	 * @param currency the ISO 4217 code of its fixed amounts and of the prices it is evaluated
	 * against
	 * @param mode how a percentage is rounded
	 * @param increment the step it is rounded to
	 */
	record MoneyTerms(String currency, RoundingMode mode, BigDecimal increment) {

		MoneyTerms {
			Objects.requireNonNull(currency, "currency");
			Objects.requireNonNull(mode, "mode");
			Objects.requireNonNull(increment, "increment");
		}

		/**
		 * Checks that an input amount is in this policy's currency and not negative.
		 * @throws CurrencyMismatchException if it is in another currency
		 */
		void requireInput(Money amount, String what) {
			if (!this.currency.equals(amount.currency())) {
				throw new CurrencyMismatchException(this.currency, amount.currency());
			}
			if (amount.isNegative()) {
				throw new IllegalArgumentException(what + " must not be negative: " + amount);
			}
		}

		/** The rounding rule, checked against the currency's exponent. */
		MoneyRounding rounding(CurrencyDefinition definition, PolicyVersion policy) {
			requireDefinition(definition);
			try {
				return MoneyRounding.toIncrement(definition, this.increment, this.mode);
			}
			catch (IllegalArgumentException ex) {
				throw new InvalidPolicyException(policy.ref().toString(), List.of("/rounding/increment: "
						+ this.increment.toPlainString() + " is finer than the minor unit of " + this.currency));
			}
		}

		/** A configured fixed amount at the currency's precision. */
		Money fixed(BigDecimal amount, CurrencyDefinition definition, PolicyVersion policy) {
			requireDefinition(definition);
			Money money = Money.of(amount, this.currency);
			if (!money.isAlignedTo(definition)) {
				throw new InvalidPolicyException(policy.ref().toString(), List.of("fixed amount " + money
						+ " has more decimal places than " + this.currency + " allows"));
			}
			return money.toCurrencyPrecision(definition);
		}

		/** Zero at the currency's precision. */
		Money zero(CurrencyDefinition definition) {
			requireDefinition(definition);
			return Money.zero(this.currency).toCurrencyPrecision(definition);
		}

		private void requireDefinition(CurrencyDefinition definition) {
			if (!definition.code().equals(this.currency)) {
				throw new CurrencyMismatchException(this.currency, definition.code());
			}
		}

	}

	/** A charge rule: what an action costs in one window. */
	sealed interface Charge {

		/** The action costs nothing. */
		record Free() implements Charge {
		}

		/** The action is not allowed. */
		record NotAllowed() implements Charge {
		}

		/** A percentage (0 to 100) of the price, rounded with the policy's rounding. */
		record PercentageOfPrice(BigDecimal percent) implements Charge {

			public PercentageOfPrice {
				Objects.requireNonNull(percent, "percent");
			}

		}

		/**
		 * A fixed fee in the policy's currency.
		 * <p>
		 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, open question 3): whether
		 * a fixed fee may exceed the price is not decided; it is returned as configured, uncapped.
		 */
		record Fixed(BigDecimal amount) implements Charge {

			public Fixed {
				Objects.requireNonNull(amount, "amount");
			}

		}

	}

	/** A charge rule applied to a price. */
	record PricedCharge(ChargeOutcome outcome, @Nullable Money fee) {

	}

	/**
	 * Applies a charge rule to a price, exactly, rounding a percentage once with the policy's
	 * rule. The price must already be in the policy's currency.
	 */
	static PricedCharge price(Charge charge, Money price, MoneyTerms terms, CurrencyDefinition definition,
			PolicyVersion policy) {
		return switch (charge) {
			case Charge.Free free -> new PricedCharge(ChargeOutcome.FREE, terms.zero(definition));
			case Charge.NotAllowed notAllowed -> new PricedCharge(ChargeOutcome.NOT_ALLOWED, null);
			case Charge.Fixed fixed -> new PricedCharge(ChargeOutcome.FEE, terms.fixed(fixed.amount(), definition, policy));
			case Charge.PercentageOfPrice percentage -> new PricedCharge(ChargeOutcome.FEE,
					percentOf(price, percentage.percent(), terms.rounding(definition, policy)));
		};
	}

	/** {@code percent} % of {@code amount}, calculated exactly and rounded once. */
	static Money percentOf(Money amount, BigDecimal percent, MoneyRounding rounding) {
		return amount.multipliedBy(percent.movePointLeft(2)).round(rounding);
	}

}
