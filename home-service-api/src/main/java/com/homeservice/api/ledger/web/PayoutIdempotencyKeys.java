package com.homeservice.api.ledger.web;

import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The contract's Idempotency-Key header (fulfilment.yaml IdempotencyKey): required by the payout operations that create a record. */
final class PayoutIdempotencyKeys {

	private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9-]{16,64}$");

	private PayoutIdempotencyKeys() {
	}

	/** @throws InvalidKey (400) for a missing or malformed key */
	static String require(@Nullable String key) {
		if (key == null || !KEY.matcher(key).matches()) {
			throw new InvalidKey();
		}
		return key;
	}

	/** A missing or malformed Idempotency-Key: 400. */
	@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The Idempotency-Key header is missing or malformed.")
	static final class InvalidKey extends RuntimeException {

		private static final long serialVersionUID = 1L;

		InvalidKey() {
			super("The Idempotency-Key header is missing or malformed");
		}

	}

}
