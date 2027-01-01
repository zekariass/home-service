package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Separation of duties refuses this staff member (Design §9.2; ledger.yaml MAKER-CHECKER and
 * SEPARATION OF DUTIES): the maker deciding or exporting their own batch, a checker paid by the
 * batch, someone other than the first exporter exporting again, or the exporter uploading the
 * bank's result; or a provider account without a provider record adding a payout method. 403.
 */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "Separation of duties does not allow this staff member to do this.")
public class PayoutNotPermittedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/** @param diagnostic for logs: which rule refused, never personal data */
	public PayoutNotPermittedException(String diagnostic) {
		super("Payout action not permitted: " + diagnostic);
	}

}
