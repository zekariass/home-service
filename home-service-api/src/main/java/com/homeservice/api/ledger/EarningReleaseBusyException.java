package com.homeservice.api.ledger;

import java.util.UUID;

/**
 * The release timer found its earning locked by a request: it throws so the timer engine retries
 * later, instead of waiting for the lock while it holds the timer's row.
 */
class EarningReleaseBusyException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	EarningReleaseBusyException(UUID earningId) {
		super("Earning " + earningId + " is locked by another transaction; the release is retried", null, false, false);
	}

}
