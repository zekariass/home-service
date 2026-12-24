package com.homeservice.api.shared.storage;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * UUIDv7 (RFC 9562): a 48-bit Unix millisecond timestamp followed by random bits.
 * <p>
 * Temporary: P0.05 adds the shared UUIDv7 generator. When it is merged, use it and delete this
 * class.
 */
final class UuidV7 {

	private static final SecureRandom RANDOM = new SecureRandom();

	private UuidV7() {
	}

	static UUID next(Clock clock) {
		long millis = clock.millis();
		long randomHigh = RANDOM.nextLong();
		long randomLow = RANDOM.nextLong();
		long mostSignificant = (millis << 16) | 0x7000L | (randomHigh & 0x0FFFL);
		long leastSignificant = (randomLow & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
		return new UUID(mostSignificant, leastSignificant);
	}

}
