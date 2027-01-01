package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The checker of a reversal request is its maker (Design §9.2 maker-checker): 403. */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "The staff member who asked for a reversal cannot decide it.")
public class EarningReversalMakerCannotDecideException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public EarningReversalMakerCannotDecideException() {
		super("The maker of a reversal request cannot decide it");
	}

}
