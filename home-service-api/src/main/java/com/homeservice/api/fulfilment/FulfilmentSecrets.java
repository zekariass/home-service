package com.homeservice.api.fulfilment;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Fulfilment's secrets ({@code home-service.fulfilment.secrets}), from the secrets manager in a
 * deployment. Local and test runs may generate throwaway ones ({@code generate-missing}), which staging
 * and production refuse.
 *
 * @param checkInCodeKey the HMAC key the check-in codes and QR values are derived with (CHECK-IN
 * CODE), Base64, at least 32 bytes; deployment secret {@code FULFILMENT_CHECK_IN_CODE_KEY}. Customers are
 * shown the codes derived with this key
 * @param previousCheckInCodeKey the check-in code key before the last rotation, if still configured;
 * deployment secret {@code FULFILMENT_PREVIOUS_CHECK_IN_CODE_KEY}. A code or QR value derived with it is
 * still accepted, so a customer who read the code before a rotation can still show it. To rotate: move
 * the current key here and set a new current key; remove this one once the longest check-in window
 * since the rotation has passed (never generated)
 * @param idempotencyFingerprintKey the HMAC key of the fingerprints kept with Idempotency-Keys
 * (OFFLINE AND RETRIES), Base64, at least 32 bytes; deployment secret
 * {@code FULFILMENT_IDEMPOTENCY_FINGERPRINT_KEY}
 * @param generateMissing whether a missing key is generated (local and test only)
 */
@ConfigurationProperties("home-service.fulfilment.secrets")
record FulfilmentSecrets(@Nullable String checkInCodeKey, @Nullable String previousCheckInCodeKey,
		@Nullable String idempotencyFingerprintKey, boolean generateMissing) {

	private static final Logger log = LoggerFactory.getLogger(FulfilmentSecrets.class);

	private static final int MIN_KEY_BYTES = 32;

	@Override
	public String toString() {
		return "FulfilmentSecrets[checkInCodeKey=<hidden>, previousCheckInCodeKey=<hidden>, "
				+ "idempotencyFingerprintKey=<hidden>, generateMissing=" + this.generateMissing + "]";
	}

	byte[] checkInCodeKey(Environment environment) {
		return key(this.checkInCodeKey, "check-in-code-key", "FULFILMENT_CHECK_IN_CODE_KEY", environment);
	}

	/** The previous check-in code key, if configured (never generated). */
	Optional<byte[]> previousCheckInCodeKeyBytes() {
		if (this.previousCheckInCodeKey == null || this.previousCheckInCodeKey.isBlank()) {
			return Optional.empty();
		}
		return Optional.of(decode(this.previousCheckInCodeKey, "previous-check-in-code-key"));
	}

	byte[] idempotencyFingerprintKey(Environment environment) {
		return key(this.idempotencyFingerprintKey, "idempotency-fingerprint-key",
				"FULFILMENT_IDEMPOTENCY_FINGERPRINT_KEY", environment);
	}

	private byte[] key(@Nullable String configured, String name, String variable, Environment environment) {
		if (configured == null || configured.isBlank()) {
			if (!this.generateMissing || environment.acceptsProfiles(Profiles.of("staging | prod"))) {
				throw new IllegalStateException(
						"home-service.fulfilment.secrets." + name + " (" + variable + ") is required");
			}
			byte[] generated = new byte[MIN_KEY_BYTES];
			new SecureRandom().nextBytes(generated);
			log.warn("No {} configured: generated a throwaway one, which changes on every start.", name);
			return generated;
		}
		return decode(configured, name);
	}

	private static byte[] decode(String configured, String name) {
		byte[] key;
		try {
			key = Base64.getDecoder().decode(configured.strip());
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException("home-service.fulfilment.secrets." + name + " is not valid Base64");
		}
		if (key.length < MIN_KEY_BYTES) {
			throw new IllegalStateException(
					"home-service.fulfilment.secrets." + name + " must be at least " + MIN_KEY_BYTES + " bytes");
		}
		return key;
	}

}
