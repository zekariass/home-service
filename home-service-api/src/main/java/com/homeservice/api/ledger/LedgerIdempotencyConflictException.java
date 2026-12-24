package com.homeservice.api.ledger;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A business event was posted again with the same source key but different content (another
 * amount, account or reference). The ledger keeps the first posting and writes nothing; the
 * caller has a bug or two events share a key. The message names the source key and what differs
 * (never amounts or provider IDs), so it is safe to log.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "This event was already recorded with different content.")
public class LedgerIdempotencyConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final String sourceKey;

	public LedgerIdempotencyConflictException(String sourceKey, String what) {
		super("Source key " + sourceKey + " was already recorded with different content: " + what);
		this.sourceKey = sourceKey;
	}

	public String sourceKey() {
		return this.sourceKey;
	}

}
