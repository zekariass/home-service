package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;

import com.homeservice.api.scheduling.policy.PolicyTerms.Charge;
import com.homeservice.api.scheduling.policy.PolicyTerms.MoneyTerms;
import com.homeservice.api.scheduling.policy.PolicyTerms.PricedCharge;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * A placement replacement policy. The format is documented on {@link PolicyKind#REPLACEMENT}.
 *
 * @param money the currency and rounding
 * @param trialDays the trial's length in calendar days, 0 or more
 * @param replacementWithin how long operations have to find a replacement
 * @param afterTrial the charge for a replacement the customer asks for after the trial
 */
record ReplacementPolicy(MoneyTerms money, int trialDays, Duration replacementWithin, Charge afterTrial) {

	ReplacementPolicy {
		Objects.requireNonNull(money, "money");
		Objects.requireNonNull(replacementWithin, "replacementWithin");
		Objects.requireNonNull(afterTrial, "afterTrial");
	}

	/**
	 * What a replacement the customer asks for at {@code now} costs. A pure function of its
	 * arguments. The trial ends {@code trialDays} calendar days after the placement's start, at the
	 * same local time in {@code zone}; a request before then is within the trial and free.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O8): a request made before
	 * the placement has even started (or any request with {@code trialDays} 0 made before the
	 * start) counts as within the trial and is free. Design §4.2 only says a replacement during
	 * the trial is free; the owner confirms the before-start case. Whether the trial length is a
	 * policy value or a term of each offer (§4.2 step 4) is O5.
	 */
	ReplacementQuote evaluateCustomerRequest(PolicyVersion policy, Instant placementStart, ZoneId zone, Instant now,
			Money monthlyFee, CurrencyDefinition currency) {
		this.money.requireInput(monthlyFee, "Monthly fee", currency);
		Instant trialEndsAt = placementStart.atZone(zone).plusDays(this.trialDays).toInstant();
		if (now.isBefore(trialEndsAt)) {
			return new ReplacementQuote(policy, now, trialEndsAt, true, ChargeOutcome.FREE, this.money.zero(currency));
		}
		PricedCharge priced = PolicyTerms.price(this.afterTrial, monthlyFee, this.money, currency, policy);
		return new ReplacementQuote(policy, now, trialEndsAt, false, priced.outcome(), priced.fee());
	}

	/** The replacement guarantee's deadline for cover that ended at {@code coverEndedAt}. */
	ReplacementDeadline deadline(PolicyVersion policy, Instant coverEndedAt) {
		return new ReplacementDeadline(policy, coverEndedAt, coverEndedAt.plus(this.replacementWithin));
	}

}
