package com.homeservice.api.scheduling.agreement;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The job details passed to {@link AgreementService#createFromAcceptedOffer} cannot be the
 * agreement's snapshot (Plan P1.SL2): the current market's catalogue has no active service with
 * the code, or that service has no active variant with the code, so its risk tier cannot be taken.
 * The API answers 422. The message names the codes only (they are not personal data).
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The job details are not valid.")
public class InvalidJobDetailsException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	/**
	 * Why the job details were refused.
	 * <p>
	 * OPEN-QUESTION (P1.SL2, Q2): whether an offer may still be accepted when its service or
	 * variant was deactivated after the offer was sent is not settled (Design §5.6 says only that
	 * catalogue changes are versioned configuration). Placeholder: refused, as P1.SL's Q3 does for
	 * a deactivated zone, since the risk tier of an inactive service cannot be read and assignment
	 * checks eligibility against it.
	 */
	public enum Reason {

		/** The current market has no active service (of an active category) with this code. */
		SERVICE_NOT_ACTIVE,

		/** The service has no active variant with this code. */
		VARIANT_NOT_ACTIVE

	}

	private final Reason reason;

	InvalidJobDetailsException(Reason reason, String serviceCode, String variantCode) {
		super("The job details are not valid: " + reason + " (service " + serviceCode + ", variant " + variantCode
				+ ")");
		this.reason = reason;
	}

	public Reason reason() {
		return this.reason;
	}

}
