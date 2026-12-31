package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A customer's service credit in the market's currency (promotions.yaml MyServiceCredits and
 * AdminServiceCredits). Credit is never cash: it can only be spent on the customer's own invoices.
 *
 * @param available what can be spent at a checkout now: what remains of the ACTIVE grants that have
 * not expired, less what is held
 * @param held what is reserved at open checkouts
 * @param nextExpiry what remains of the grants that expire soonest, and when; absent when nothing
 * remains
 * @param grants the grants listed, newest first
 */
public record ServiceCreditsView(UUID customerId, Money available, Money held, @Nullable Expiry nextExpiry,
		List<ServiceCreditGrantView> grants) {

	public ServiceCreditsView {
		grants = List.copyOf(grants);
	}

	/** An amount of credit that expires at a time. */
	public record Expiry(Money amount, Instant expiresAt) {

	}

	/** Without the amounts. */
	@Override
	public String toString() {
		return "ServiceCreditsView[customerId=" + customerId + ", grants=" + grants.size() + "]";
	}

}
