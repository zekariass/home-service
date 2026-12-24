package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A transaction that cannot be reversed directly: it belongs to an earning's lifecycle (reverse
 * the earning instead, so its state and the ledger stay in step), it is itself a reversal, or the
 * actor may not correct the ledger (only staff and the system may).
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "This ledger transaction cannot be reversed.")
public class LedgerReversalNotAllowedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public LedgerReversalNotAllowedException(String message) {
		super(message);
	}

}
