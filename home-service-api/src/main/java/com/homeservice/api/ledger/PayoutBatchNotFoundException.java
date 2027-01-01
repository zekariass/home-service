package com.homeservice.api.ledger;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No payout batch with this ID exists in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No payout batch has this ID.")
public class PayoutBatchNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public PayoutBatchNotFoundException(UUID batchId) {
		super("No payout batch " + batchId + " in the current market");
	}

}
