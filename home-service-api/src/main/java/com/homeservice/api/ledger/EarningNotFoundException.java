package com.homeservice.api.ledger;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No earning with this ID exists in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No earning has this ID.")
public class EarningNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public EarningNotFoundException(UUID earningId) {
		super("No earning " + earningId + " in the current market");
	}

}
