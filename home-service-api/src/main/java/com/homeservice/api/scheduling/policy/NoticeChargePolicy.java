package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.homeservice.api.scheduling.policy.PolicyTerms.Charge;
import com.homeservice.api.scheduling.policy.PolicyTerms.MoneyTerms;
import com.homeservice.api.scheduling.policy.PolicyTerms.PricedCharge;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * A cancellation or rescheduling policy: notice tiers, each with a charge, and a rule for after
 * the start. The format and the boundary rule are documented on {@link PolicyKind#CANCELLATION}.
 *
 * @param money the currency and rounding
 * @param tiers from the longest {@code minNotice} to the shortest, the last one zero
 * @param afterStart the rule once the start has passed
 */
record NoticeChargePolicy(MoneyTerms money, List<Tier> tiers, Rule afterStart) {

	NoticeChargePolicy {
		Objects.requireNonNull(money, "money");
		tiers = List.copyOf(tiers);
		Objects.requireNonNull(afterStart, "afterStart");
	}

	/**
	 * What the action costs at {@code now}, for an occurrence starting at {@code occurrenceStart}
	 * with the given price. A pure function of its arguments.
	 * <p>
	 * The notice is the elapsed time between the two instants, so it does not depend on a time
	 * zone or a daylight-saving change. The first tier whose {@code minNotice} the notice reaches
	 * ({@code notice >= minNotice}) applies; once the start has passed ({@code notice < 0}) the
	 * {@code afterStart} rule applies.
	 * @throws com.homeservice.api.shared.money.CurrencyMismatchException if the price is not in the
	 * policy's currency
	 * @throws IllegalArgumentException if the price is negative or has more decimal places than the
	 * currency allows
	 */
	NoticeChargeQuote evaluate(PolicyVersion policy, Instant occurrenceStart, Instant now, Money price,
			CurrencyDefinition currency) {
		this.money.requireInput(price, "Occurrence price", currency);
		Duration notice = Duration.between(now, occurrenceStart);
		if (notice.isNegative()) {
			PricedCharge priced = PolicyTerms.price(this.afterStart.charge(), price, this.money, currency, policy);
			return new NoticeChargeQuote(policy, now, occurrenceStart, notice, null, priced.outcome(), priced.fee(),
					this.afterStart.providerCompensated());
		}
		for (Tier tier : this.tiers) {
			if (notice.compareTo(tier.minNotice()) >= 0) {
				PricedCharge priced = PolicyTerms.price(tier.charge(), price, this.money, currency, policy);
				return new NoticeChargeQuote(policy, now, occurrenceStart, notice, tier.minNotice(), priced.outcome(),
						priced.fee(), tier.providerCompensated());
			}
		}
		// Unreachable for validated content, whose last tier has a minNotice of zero.
		throw new InvalidPolicyException(policy.ref().toString(), List.of("no tier covers a notice of " + notice));
	}

	/**
	 * One notice tier.
	 *
	 * @param minNotice the shortest notice this tier applies to
	 * @param charge what the action costs
	 * @param providerCompensated whether the provider is owed their late-cancellation share
	 */
	record Tier(Duration minNotice, Charge charge, boolean providerCompensated) {

		Tier {
			Objects.requireNonNull(minNotice, "minNotice");
			Objects.requireNonNull(charge, "charge");
		}

	}

	/**
	 * The rule after the start.
	 *
	 * @param charge what the action costs
	 * @param providerCompensated whether the provider is owed their late-cancellation share
	 */
	record Rule(Charge charge, boolean providerCompensated) {

		Rule {
			Objects.requireNonNull(charge, "charge");
		}

	}

}
