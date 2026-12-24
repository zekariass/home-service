package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * An offer that already has an agreement was accepted again with different terms (another offer
 * version, party, price, schedule or policy key). Creating an agreement is idempotent only for
 * the same input; anything else is refused rather than silently answered with the first
 * agreement. The API answers 409.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The offer already has an agreement with other terms.")
public class OfferAlreadyAgreedException extends RuntimeException {

	private final UUID agreementId;

	public OfferAlreadyAgreedException(UUID offerId, UUID agreementId, String difference) {
		super("Offer " + offerId + " already has agreement " + agreementId + " with another " + difference);
		this.agreementId = agreementId;
	}

	/** The agreement the offer already has. */
	public UUID agreementId() {
		return this.agreementId;
	}

}
