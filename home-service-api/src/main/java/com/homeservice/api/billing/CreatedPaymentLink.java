package com.homeservice.api.billing;

import java.net.URI;

import org.jspecify.annotations.Nullable;

/**
 * A payment link as its creation answers it.
 * @param url the link's URL, with its token: only in the answer that created the link, never in a
 * replay of it (no reversible copy of a token is kept). A bearer secret: never log it, put it in an
 * event or store it.
 */
public record CreatedPaymentLink(PaymentLinkView link, @Nullable URI url) {

	/** Without the URL, which holds the token. */
	@Override
	public String toString() {
		return "CreatedPaymentLink[link=" + this.link.id() + ", url=" + ((this.url != null) ? "(hidden)" : "none") + "]";
	}

}
