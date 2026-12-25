package com.homeservice.api.billing;

import java.util.Objects;
import java.util.UUID;

/**
 * The payment link a request's token names, and its market, which the request then acts in. Holds no
 * token. Only {@link PaymentLinkService#resolve} makes one, after the token was checked, so another
 * module cannot name a link it was not given a token for.
 */
public final class PaymentLinkAccess {

	private final UUID linkId;

	private final UUID marketId;

	PaymentLinkAccess(UUID linkId, UUID marketId) {
		this.linkId = Objects.requireNonNull(linkId, "linkId");
		this.marketId = Objects.requireNonNull(marketId, "marketId");
	}

	/** The link the token names. */
	public UUID linkId() {
		return this.linkId;
	}

	/** The link's market, which the request acts in. */
	public UUID marketId() {
		return this.marketId;
	}

	@Override
	public String toString() {
		return "PaymentLinkAccess[linkId=" + this.linkId + "]";
	}

}
