package com.homeservice.api.assignment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.persistence.IdempotencyQueries;
import com.homeservice.api.assignment.persistence.IdempotencyQueries.KeyRow;

/**
 * Idempotency-Keys of the module's creates and provider actions (assignment.yaml OFFLINE AND
 * RETRIES; fulfilment's IdempotencyKey rules). A key is scoped to the caller and the operation. The
 * server keeps an HMAC fingerprint of the method, path and body, never the body, and only the
 * outcome of a success (the status code and the assignment): a retry with the same key and
 * fingerprint gets the assignment as it is now with that status, a retry while the first is in
 * progress gets 409 {@code idempotency-request-in-progress}, and the same key with another path or
 * body gets 422 {@code idempotency-key-reused}. A refusal is not kept, so its retry is decided afresh
 * (and a 5xx, a 429 and a 409 {@code concurrent-change} are never kept, as the contract says).
 * <p>
 * Each step commits in a transaction of its own, before and after the request's own transaction, so
 * the key row is never held while the request takes its locks.
 */
@Component
class AssignmentIdempotency {

	private static final Logger log = LoggerFactory.getLogger(AssignmentIdempotency.class);

	private static final int MIN_KEY_BYTES = 32;

	private final IdempotencyQueries keys;

	private final AssignmentProperties properties;

	private final TransactionTemplate own;

	private final Clock clock;

	private final SecretKeySpec fingerprintKey;

	AssignmentIdempotency(IdempotencyQueries keys, AssignmentProperties properties, Secrets secrets,
			Environment environment, PlatformTransactionManager transactionManager, Clock clock) {
		this.keys = keys;
		this.properties = properties;
		this.own = new TransactionTemplate(transactionManager);
		this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
		this.fingerprintKey = new SecretKeySpec(key(secrets, environment), "HmacSHA256");
	}

	/**
	 * The module's secrets ({@code home-service.assignment.secrets}).
	 * @param idempotencyFingerprintKey the HMAC key of the fingerprints, Base64, at least 32 bytes
	 * @param generateMissing whether a missing key is generated (local and test only)
	 */
	@ConfigurationProperties("home-service.assignment.secrets")
	record Secrets(@Nullable String idempotencyFingerprintKey, boolean generateMissing) {

		@Override
		public String toString() {
			return "Secrets[idempotencyFingerprintKey=<hidden>, generateMissing=" + this.generateMissing + "]";
		}

	}

	/** One request with a key: who, which operation, the key, and what the fingerprint covers. */
	record Request(UUID callerId, String operation, String key, String method, String path, String body) {

		Request {
			Objects.requireNonNull(callerId, "callerId");
			Objects.requireNonNull(operation, "operation");
			Objects.requireNonNull(key, "key");
		}

	}

	/** What to do with a request: run it (the key is now IN_PROGRESS), or answer as its first run did. */
	sealed interface Start permits Run, Replay {

	}

	/** Run the request, then {@link #complete} or {@link #abandon} the key. */
	record Run(UUID keyId) implements Start {

	}

	/** The first run's outcome: its status and the assignment. */
	record Replay(int status, UUID assignmentId) implements Start {

	}

	/**
	 * Starts a request with its key.
	 * @throws IdempotencyRequestInProgressException while the first request with the key runs
	 * @throws IdempotencyKeyReusedException if the key was used with another path or body
	 */
	Start start(Request request) {
		String fingerprint = fingerprint(request);
		Instant now = this.clock.instant();
		Instant expiresAt = now.plus(this.properties.idempotencyKeyRetention());
		return Objects.requireNonNull(this.own.execute(status -> {
			Optional<KeyRow> existing = this.keys.lock(request.callerId(), request.operation(), request.key());
			if (existing.isPresent() && existing.get().expiresAt().isAfter(now)) {
				KeyRow row = existing.get();
				if (!row.fingerprint().equals(fingerprint)) {
					throw new IdempotencyKeyReusedException();
				}
				if (row.responseStatus() == null || row.assignmentId() == null) {
					throw new IdempotencyRequestInProgressException();
				}
				return new Replay(row.responseStatus(), row.assignmentId());
			}
			existing.ifPresent(expired -> this.keys.delete(expired.id()));
			return new Run(this.keys.insert(request.callerId(), request.operation(), request.key(), fingerprint,
					expiresAt, now).orElseThrow(IdempotencyRequestInProgressException::new));
		}));
	}

	/** Keeps the outcome of a successful first run for its retries. */
	void complete(Run run, int status, UUID assignmentId) {
		this.own.executeWithoutResult(tx -> this.keys.complete(run.keyId(), status, assignmentId, this.clock.instant()));
	}

	/** Forgets a key whose first run did not succeed, so its retry is decided afresh. */
	void abandon(Run run) {
		this.own.executeWithoutResult(tx -> this.keys.delete(run.keyId()));
	}

	private String fingerprint(Request request) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(this.fingerprintKey);
			mac.update((request.method() + "\n" + request.path() + "\n").getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(mac.doFinal(request.body().getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is not available", ex);
		}
	}

	private static byte[] key(Secrets secrets, Environment environment) {
		String configured = secrets.idempotencyFingerprintKey();
		if (configured == null || configured.isBlank()) {
			if (!secrets.generateMissing() || environment.acceptsProfiles(Profiles.of("staging | prod"))) {
				throw new IllegalStateException("home-service.assignment.secrets.idempotency-fingerprint-key "
						+ "(ASSIGNMENT_IDEMPOTENCY_FINGERPRINT_KEY) is required");
			}
			byte[] generated = new byte[MIN_KEY_BYTES];
			new SecureRandom().nextBytes(generated);
			log.warn("No idempotency fingerprint key configured: generated a throwaway one. Idempotency-Keys will "
					+ "not match their retries after a restart.");
			return generated;
		}
		byte[] key;
		try {
			key = Base64.getDecoder().decode(configured.strip());
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalStateException("The idempotency fingerprint key is not valid Base64");
		}
		if (key.length < MIN_KEY_BYTES) {
			throw new IllegalStateException("The idempotency fingerprint key must be at least " + MIN_KEY_BYTES + " bytes");
		}
		return key;
	}

}
