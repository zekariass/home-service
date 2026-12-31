package com.homeservice.api.assignment;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.assignment.persistence.IdempotencyQueries;
import com.homeservice.api.assignment.persistence.IdempotencyQueries.KeyRow;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotency-Keys of the module's creates and provider actions (assignment.yaml OFFLINE AND
 * RETRIES; fulfilment's IdempotencyKey rules). A key is scoped to the market, the caller and the
 * operation. The server keeps an HMAC fingerprint of the method, the path and the request's fields
 * (each length-prefixed, so no two different requests share one), never the body, and the outcome
 * of the first final answer: a retry with the same key and fingerprint gets it again (a success as
 * the assignment is now, a refusal as {@link IdempotentRefusalReplayException}), a retry while the
 * first is in progress gets 409 {@code idempotency-request-in-progress}, and the same key with another
 * path or body gets 422 {@code idempotency-key-reused}.
 * <p>
 * Kept: a success, and a refusal with a 4xx status, except a 429 and a 409 {@code concurrent-change}
 * (a stale version, a deadlock or a lock wait given up), as fulfilment.yaml IdempotencyKey says.
 * Not kept, so the retry is decided afresh: those, and every 5xx (a busy search admission too).
 * <p>
 * The key is claimed in a transaction of its own before the request's transaction, so it is never
 * held while the request takes its locks; a success is recorded in the request's own transaction
 * ({@link #complete}), so the assignment and its key's outcome commit together; a refusal is
 * recorded after the request's transaction rolled back ({@link #settle}). A key left IN_PROGRESS
 * (its instance stopped between the two) is taken over by a retry after
 * {@code idempotency-in-progress-lease}, under a new attempt; the old attempt can no longer
 * complete it. Expired keys are deleted by an hourly timer per market ({@link #PURGE_ACTION}).
 */
@Component
class AssignmentIdempotency {

	/** The timer that deletes a market's expired keys, one per hour in which keys expire. */
	static final String PURGE_ACTION = "assignment.idempotency-purge";

	static final String PURGE_TARGET_TYPE = "assignment.idempotency-keys";

	private static final Logger log = LoggerFactory.getLogger(AssignmentIdempotency.class);

	private static final int MIN_KEY_BYTES = 32;

	/** The 409 problem types that are never kept (a retry may be answered differently). */
	private static final Set<String> TRANSIENT_CONFLICTS = Set.of(IdempotencyRequestInProgressException.TYPE,
			"urn:home-service:problem:concurrent-change");

	private static final JsonMapper ERRORS = JsonMapper.builder().build();

	private final IdempotencyQueries keys;

	private final AssignmentProperties properties;

	private final Timers timers;

	private final TransactionTemplate own;

	private final Clock clock;

	private final SecretKeySpec fingerprintKey;

	AssignmentIdempotency(IdempotencyQueries keys, AssignmentProperties properties, Secrets secrets, Timers timers,
			Environment environment, PlatformTransactionManager transactionManager, Clock clock) {
		this.keys = keys;
		this.properties = properties;
		this.timers = timers;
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

	/**
	 * One request with a key: who, which operation, the key, and what the fingerprint covers.
	 * @param fields the request's fields in a fixed order, null for an absent one
	 */
	record Request(UUID callerId, String operation, String key, String method, String path,
			List<@Nullable String> fields) {

		Request {
			Objects.requireNonNull(callerId, "callerId");
			Objects.requireNonNull(operation, "operation");
			Objects.requireNonNull(key, "key");
			Objects.requireNonNull(method, "method");
			Objects.requireNonNull(path, "path");
			fields = new ArrayList<>(fields);
		}

	}

	/** What to do with a request: run it (the key is now IN_PROGRESS), or answer as its first run did. */
	sealed interface Start permits Run, Replay {

	}

	/** Run the request under this attempt, then {@link #complete} or {@link #settle} the key. */
	record Run(UUID keyId, UUID attempt) implements Start {

	}

	/**
	 * The first run's outcome: its status and the assignment for a success, or the refusal to throw
	 * again.
	 */
	record Replay(int status, @Nullable UUID assignmentId, @Nullable IdempotentRefusalReplayException refusal)
			implements Start {

	}

	/**
	 * Starts a request with its key, in a transaction of its own.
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
				if (row.done()) {
					return replay(row);
				}
				if (row.updatedAt().plus(this.properties.idempotencyInProgressLease()).isAfter(now)) {
					throw new IdempotencyRequestInProgressException();
				}
				UUID attempt = UUID.randomUUID();
				this.keys.takeOver(row.id(), attempt, now);
				return new Run(row.id(), attempt);
			}
			existing.ifPresent(expired -> this.keys.delete(expired.id()));
			UUID attempt = UUID.randomUUID();
			UUID id = this.keys.insert(request.callerId(), request.operation(), request.key(), fingerprint, attempt,
					expiresAt, now).orElseThrow(IdempotencyRequestInProgressException::new);
			schedulePurge(expiresAt);
			return new Run(id, attempt);
		}));
	}

	/**
	 * Keeps a success as the key's outcome, in the request's own transaction, so the two commit
	 * together.
	 * @throws OptimisticLockingFailureException if a retry took the key over meanwhile: the request
	 * then rolls back, and the retry's outcome is the key's
	 * @throws IllegalStateException outside a transaction
	 */
	void complete(Run run, int status, UUID assignmentId) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("A key's success is kept in the request's transaction");
		}
		if (!this.keys.complete(run.keyId(), run.attempt(), status, assignmentId, this.clock.instant())) {
			throw new OptimisticLockingFailureException("Idempotency key " + run.keyId() + " was taken over");
		}
	}

	/**
	 * After the request's transaction failed: keeps a final refusal as the key's outcome, or forgets
	 * the key so its retry is decided afresh. In a transaction of its own; a failure here is logged
	 * and left to the lease.
	 */
	void settle(Run run, RuntimeException failure) {
		try {
			Optional<Refusal> kept = keptRefusal(failure);
			this.own.executeWithoutResult(tx -> {
				if (kept.isPresent()) {
					Refusal refusal = kept.get();
					this.keys.refuse(run.keyId(), run.attempt(), refusal.status(), refusal.type(), refusal.title(),
							refusal.errors().isEmpty() ? null : ERRORS.writeValueAsString(refusal.errors()),
							this.clock.instant());
				}
				else {
					this.keys.forget(run.keyId(), run.attempt());
				}
			});
		}
		catch (RuntimeException ex) {
			log.warn("Could not settle idempotency key {} ({}); its lease will release it", run.keyId(),
					ex.getClass().getName());
		}
	}

	/** Deletes the current market's expired keys (the purge timer's work, in its transaction). */
	int purge() {
		return this.keys.purgeExpired(this.clock.instant());
	}

	/** A refusal as kept: no values, only the status, the problem type and title and the input-error codes. */
	record Refusal(int status, String type, String title, List<Map<String, String>> errors) {

	}

	/** The refusal a failure is kept as, or empty when it is not kept. */
	static Optional<Refusal> keptRefusal(RuntimeException failure) {
		if (failure instanceof IdempotentRefusalReplayException) {
			return Optional.empty();
		}
		if (failure instanceof JobOfferUnavailableException unavailable && !unavailable.kept()) {
			// A concurrent change answered as unavailable: a retry may be answered differently.
			return Optional.empty();
		}
		if (failure instanceof ErrorResponse response) {
			int status = response.getStatusCode().value();
			ProblemDetail body = response.getBody();
			String type = (body.getType() != null) ? body.getType().toString() : "about:blank";
			if (!kept(status) || (status == HttpStatus.CONFLICT.value() && TRANSIENT_CONFLICTS.contains(type))) {
				return Optional.empty();
			}
			String title = (body.getTitle() != null) ? body.getTitle() : reason(status);
			return Optional.of(new Refusal(status, type, title, errors(failure)));
		}
		ResponseStatus declared = AnnotatedElementUtils.findMergedAnnotation(failure.getClass(), ResponseStatus.class);
		if (declared != null && kept(declared.code().value())) {
			return Optional.of(new Refusal(declared.code().value(), "about:blank", declared.code().getReasonPhrase(),
					List.of()));
		}
		return Optional.empty();
	}

	private static boolean kept(int status) {
		return status >= 400 && status < 500 && status != HttpStatus.TOO_MANY_REQUESTS.value();
	}

	private static String reason(int status) {
		HttpStatus known = HttpStatus.resolve(status);
		return (known != null) ? known.getReasonPhrase() : "Refused";
	}

	private static List<Map<String, String>> errors(RuntimeException failure) {
		if (failure instanceof InvalidAssignmentInputException invalid) {
			return invalid.errors()
				.stream()
				.map(error -> Map.of("pointer", error.pointer(), "code", error.code()))
				.toList();
		}
		return List.of();
	}

	private static Replay replay(KeyRow row) {
		int status = Objects.requireNonNull(row.responseStatus());
		if (row.assignmentId() != null) {
			return new Replay(status, row.assignmentId(), null);
		}
		List<Map<String, String>> errors = (row.problemErrors() != null)
				? ERRORS.readValue(row.problemErrors(), new TypeReference<List<Map<String, String>>>() {
				}) : List.of();
		return new Replay(status, null, new IdempotentRefusalReplayException(status,
				Objects.requireNonNull(row.problemType()), Objects.requireNonNull(row.problemTitle()), errors));
	}

	/**
	 * One purge per market and hour in which keys expire: due at the end of that hour, the same timer
	 * for every key of the hour (its idempotency key names the market and the hour).
	 */
	private void schedulePurge(Instant expiresAt) {
		Instant due = expiresAt.truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
		UUID marketId = MarketScope.require();
		this.timers.schedule(TimerRequest.of(TimerTarget.of(PURGE_TARGET_TYPE, marketId), PURGE_ACTION, due)
			.withIdempotencyKey(PURGE_ACTION + ":" + marketId + ":" + due));
	}

	/** The HMAC of the method, the path and every field, each length-prefixed (a null as length -1). */
	private String fingerprint(Request request) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(this.fingerprintKey);
			field(mac, request.method());
			field(mac, request.path());
			for (String value : request.fields()) {
				field(mac, value);
			}
			return HexFormat.of().formatHex(mac.doFinal());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is not available", ex);
		}
	}

	private static void field(Mac mac, @Nullable String value) {
		if (value == null) {
			mac.update(ByteBuffer.allocate(4).putInt(-1).array());
			return;
		}
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		mac.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
		mac.update(bytes);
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
