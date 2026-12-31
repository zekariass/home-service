package com.homeservice.api.training;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The training module's server key, under which quiz submissions and Idempotency-Key requests are
 * kept only as HMAC-SHA256 fingerprints (training.yaml "QUIZZES", "Retries"). A plain hash would
 * not do: the answers to a short quiz are few enough to try them all.
 * <p>
 * Each purpose has its own key, derived from the configured one, so a fingerprint made for one
 * purpose never matches another. Every fingerprint is stored with the key's ID, so the key can be
 * rotated: fingerprints made with the previous key still match while it is configured. <b>Fail
 * closed:</b> outside the local and test profiles the API refuses to start without a key. Nothing
 * here is ever logged.
 */
final class TrainingSecrets {

	enum Purpose {

		/** A quiz submission's language and answers. */
		QUIZ_SUBMISSION("quiz-submission"),

		/** An Idempotency-Key request's method, path and canonical body. */
		IDEMPOTENCY_REQUEST("idempotency-request");

		private final String label;

		Purpose(String label) {
			this.label = label;
		}

	}

	static final int MIN_KEY_BYTES = 32;

	private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,39}");

	private static final Logger log = LoggerFactory.getLogger(TrainingSecrets.class);

	private final String keyId;

	private final byte[] key;

	private final @Nullable String previousKeyId;

	private final byte @Nullable [] previousKey;

	private TrainingSecrets(String keyId, byte[] key, @Nullable String previousKeyId, byte @Nullable [] previousKey) {
		this.keyId = keyId;
		this.key = key.clone();
		this.previousKeyId = previousKeyId;
		this.previousKey = (previousKey != null) ? previousKey.clone() : null;
	}

	/**
	 * Reads the configured key.
	 * @param development whether only the local or test profile is active: then a missing key is
	 * replaced by a throwaway one
	 * @throws IllegalStateException if the key is missing outside development, or malformed
	 */
	static TrainingSecrets load(TrainingProperties properties, boolean development) {
		String configured = properties.fingerprintKey();
		if (configured == null || configured.isBlank()) {
			if (!development) {
				throw new IllegalStateException("Missing secret home-service.training.fingerprint-key "
						+ "(TRAINING_FINGERPRINT_KEY): supply it from the secrets manager");
			}
			byte[] generated = new byte[MIN_KEY_BYTES];
			new SecureRandom().nextBytes(generated);
			log.warn("No training fingerprint key configured: generated a throwaway one. Quiz resends and "
					+ "Idempotency-Key retries will not be recognised after a restart.");
			return new TrainingSecrets("generated-" + UUID.randomUUID().toString().substring(0, 8), generated, null,
					null);
		}
		String id = keyId(properties.fingerprintKeyId());
		byte[] secret = secret(id, configured);
		String previous = properties.previousFingerprintKey();
		if (previous == null || previous.isBlank()) {
			return new TrainingSecrets(id, secret, null, null);
		}
		String previousId = keyId(properties.previousFingerprintKeyId());
		if (previousId.equals(id)) {
			throw new IllegalStateException("The previous training fingerprint key needs its own key ID");
		}
		return new TrainingSecrets(id, secret, previousId, secret(previousId, previous));
	}

	private static String keyId(@Nullable String id) {
		if (id == null || !KEY_ID.matcher(id).matches()) {
			throw new IllegalStateException("The training fingerprint key ID is 1 to 40 letters, digits and hyphens");
		}
		return id;
	}

	private static byte[] secret(String id, String configured) {
		byte[] secret;
		try {
			secret = Base64.getDecoder().decode(configured.strip());
		}
		catch (IllegalArgumentException ex) {
			// The message must not echo any part of the key.
			throw new IllegalStateException("Training fingerprint key " + id + " is not valid Base64");
		}
		if (secret.length < MIN_KEY_BYTES) {
			throw new IllegalStateException(
					"Training fingerprint key " + id + " must be at least " + MIN_KEY_BYTES + " bytes");
		}
		return secret;
	}

	/** The ID of the key fingerprints are computed with. */
	String keyId() {
		return this.keyId;
	}

	/** HMAC-SHA256 of {@code value} under this purpose's key. */
	byte[] fingerprint(Purpose purpose, String value) {
		return fingerprint(this.key, purpose, value);
	}

	private static byte[] fingerprint(byte[] key, Purpose purpose, String value) {
		return hmac(hmac(key, "home-service/training/" + purpose.label), value);
	}

	/**
	 * Whether {@code stored} is the fingerprint of {@code value}, computed with the key
	 * {@code storedKeyId}, the current key or the previous one; in constant time. A fingerprint made
	 * with any other key never matches.
	 */
	boolean matches(Purpose purpose, String value, byte @Nullable [] stored, @Nullable String storedKeyId) {
		if (stored == null || storedKeyId == null) {
			return false;
		}
		byte[] key = this.keyId.equals(storedKeyId) ? this.key
				: storedKeyId.equals(this.previousKeyId) ? this.previousKey : null;
		return key != null && MessageDigest.isEqual(stored, fingerprint(key, purpose, value));
	}

	@Override
	public String toString() {
		return "TrainingSecrets[keyId=" + this.keyId + ", previousKeyId=" + this.previousKeyId + "]";
	}

	private static byte[] hmac(byte[] key, String value) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available", ex);
		}
	}

}
