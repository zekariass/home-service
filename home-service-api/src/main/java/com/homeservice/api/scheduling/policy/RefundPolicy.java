package com.homeservice.api.scheduling.policy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.policy.PolicyTerms.MoneyTerms;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * A refund policy: one rule per {@link RefundCase}. The format is documented on
 * {@link PolicyKind#REFUND}.
 *
 * @param money the currency and rounding
 * @param rules the rule of every case
 */
record RefundPolicy(MoneyTerms money, Map<RefundCase, Rule> rules) {

	RefundPolicy {
		Objects.requireNonNull(money, "money");
		rules = Map.copyOf(rules);
	}

	/**
	 * What is refunded in {@code refundCase} from {@code basis}. A pure function of its arguments.
	 * @throws com.homeservice.api.shared.money.CurrencyMismatchException if the amounts are not in
	 * the policy's currency
	 * @throws IllegalArgumentException if the rule is {@link RefundRuleType#PRO_RATA} and the basis
	 * has no cover gap, or an amount has more decimal places than the currency allows
	 */
	RefundQuote evaluate(PolicyVersion policy, RefundCase refundCase, RefundBasis basis, Instant now,
			CurrencyDefinition currency) {
		this.money.requireInput(basis.paid(), "Paid amount", currency);
		this.money.requireInput(basis.charge(), "Charge", currency);
		Rule rule = this.rules.get(refundCase);
		if (rule == null) {
			throw new InvalidPolicyException(policy.ref().toString(), List.of("/cases/" + refundCase + " is missing"));
		}
		Money paid = basis.paid();
		Money refund = switch (rule.type()) {
			case FULL -> paid.toCurrencyPrecision(currency);
			case NONE -> this.money.zero(currency);
			case PERCENTAGE_OF_PAID -> PolicyTerms.percentOf(paid, Objects.requireNonNull(rule.percent()),
					this.money.rounding(currency, policy));
			case PAID_MINUS_CHARGE -> {
				Money rest = paid.minus(basis.charge());
				yield rest.isNegative() ? this.money.zero(currency) : rest;
			}
			case PRO_RATA -> {
				RefundBasis.CoverGap gap = basis.coverGap();
				if (gap == null) {
					throw new IllegalArgumentException("A PRO_RATA refund needs the cover gap");
				}
				MoneyRounding rounding = this.money.rounding(currency, policy);
				yield PolicyTerms.atMost(paid.multipliedBy(gap.uncoveredUnits())
					.dividedBy(BigDecimal.valueOf(gap.periodUnits()), rounding), paid, currency);
			}
		};
		refund = refund.toCurrencyPrecision(currency);
		paid = paid.toCurrencyPrecision(currency);
		return new RefundQuote(policy, now, refundCase, rule.type(), paid, refund, paid.minus(refund));
	}

	/**
	 * The rule of one case.
	 *
	 * @param type the rule type
	 * @param percent the percentage, only for {@link RefundRuleType#PERCENTAGE_OF_PAID}
	 */
	record Rule(RefundRuleType type, @Nullable BigDecimal percent) {

		Rule {
			Objects.requireNonNull(type, "type");
			if ((type == RefundRuleType.PERCENTAGE_OF_PAID) != (percent != null)) {
				throw new IllegalArgumentException("Only a PERCENTAGE_OF_PAID rule has a percentage");
			}
		}

	}

}
