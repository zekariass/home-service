package com.homeservice.api.ledger;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No ledger transaction with this ID exists in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No ledger transaction has this ID.")
public class LedgerTransactionNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public LedgerTransactionNotFoundException(UUID transactionId) {
		super("No ledger transaction " + transactionId + " in the current market");
	}

}
