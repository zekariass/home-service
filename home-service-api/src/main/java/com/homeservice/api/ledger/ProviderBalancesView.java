package com.homeservice.api.ledger;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * What the platform owes one provider in one currency, by earning state, each the sum of the
 * entries of the provider's account of that type. A ledger balance is a statement of what is
 * owed, never a safeguarded wallet (Design §10.8).
 *
 * @param providerId the provider
 * @param currency the currency
 * @param pending earnings still in their hold ({@code PROVIDER_PAYABLES_PENDING})
 * @param available earnings eligible for payout ({@code PROVIDER_PAYABLES_AVAILABLE})
 * @param inPayout earnings in an unconfirmed payout ({@code PROVIDER_PAYABLES_IN_PAYOUT})
 * @param tips tips owed to the provider ({@code TIPS_PAYABLE})
 */
public record ProviderBalancesView(UUID providerId, String currency, Money pending, Money available, Money inPayout,
		Money tips) {

	public ProviderBalancesView {
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(pending, "pending");
		Objects.requireNonNull(available, "available");
		Objects.requireNonNull(inPayout, "inPayout");
		Objects.requireNonNull(tips, "tips");
	}

	/**
	 * For logs and messages: the currency only, never the provider's ID or the balances (personal
	 * financial data must not reach logs).
	 */
	@Override
	public String toString() {
		return "ProviderBalancesView[currency=" + this.currency + "]";
	}

}
