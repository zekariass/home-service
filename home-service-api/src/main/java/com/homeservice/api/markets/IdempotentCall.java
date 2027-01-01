package com.homeservice.api.markets;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A call's Idempotency-Key and a SHA-256 (hex) of its path and body, so a key reused with another
 * request is refused (markets.yaml, the operations that take an Idempotency-Key).
 */
public record IdempotentCall(String key, String requestHash) {

	/** The contract's Idempotency-Key pattern (fulfilment.yaml IdempotencyKey). */
	public static final Pattern KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

	public IdempotentCall {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(requestHash, "requestHash");
		if (!KEY.matcher(key).matches() || !HASH.matcher(requestHash).matches()) {
			throw new IllegalArgumentException("Not an Idempotency-Key and request hash");
		}
	}

}
