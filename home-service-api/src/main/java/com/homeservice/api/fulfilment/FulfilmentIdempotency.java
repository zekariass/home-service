package com.homeservice.api.fulfilment;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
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

import com.homeservice.api.fulfilment.persistence.FulfilmentIdempotencyQueries;
import com.homeservice.api.fulfilment.persistence.FulfilmentIdempotencyQueries.KeyRow;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotency-Keys of the provider's visit-day actions (fulfilment.yaml OFFLINE AND RETRIES), as the
 * assignment module keeps its own (the same rules; each module keeps its keys in its own table). A
 * key is scoped to the market, the caller and the operation. The server keeps an HMAC fingerprint of
 * the method, the path and the request's fields (each length-prefixed), never the body, which can
 * hold a check-in code or a GPS fix, and the outcome of the first final answer: a retry with the
 * same key and fingerprint gets it again (a success as the visit is now, a refusal as
 * {@link FulfilmentRefusalReplayException}), a retry while the first is in progress gets 409
 * {@code idempotency-request-in-progress}, and the same key with another path or body gets 422
 * {@code idempotency-key-reused}.
 * <p>
 * Kept: a success, and a refusal with a 4xx status, except a 429, a 409 {@code concurrent-change} and
 * a 409 {@code check-in-window} (fulfilment.yaml IdempotencyKey). So a wrong code (422) is kept, and
 * its retry with the same key is answered again without being compared or counted again.
 * <p>
 * The key is claimed in a transaction of its own before the request's transaction; a success is
 * recorded in the request's own transaction ({@link #complete}); a refusal after the request's
 * transaction ended ({@link #settle}). Expired keys are deleted by an hourly timer per market
 * ({@link #PURGE_ACTION}).
 */
@Component
class FulfilmentIdempotency {

	/** The timer that deletes a market's expired keys, one per hour in which keys expire. */
	static final String PURGE_ACTION = "fulfilment.idempotency-purge";

	static final String PURGE_TARGET_TYPE = "fulfilment.idempotency-keys";

	private static final Logger log = LoggerFactory.getLogger(FulfilmentIdempotency.class);

	/** The 409 problem types that are never kept (a retry may be answered differently). */
	private static final Set<String> TRANSIENT_CONFLICTS = Set.of(FulfilmentIdempotencyInProgressException.TYPE,
			CheckInWindowException.TYPE, "urn:home-service:problem:concurrent-change");

	private static final JsonMapper ERRORS = JsonMapper.builder().build();

	private final FulfilmentIdempotencyQueries keys;

	private final FulfilmentProperties properties;

	private final Timers timers;

	private final TransactionTemplate own;

	private final Clock clock;

	private final SecretKeySpec fingerprintKey;

	FulfilmentIdempotency(FulfilmentIdempotencyQueries keys, FulfilmentProperties properties, FulfilmentSecrets secrets,
			Timers timers, Environment environment, PlatformTransactionManager transactionManager, Clock clock) {
		this.keys = keys;
		this.properties = properties;
		this.timers = timers;
		this.own = new TransactionTemplate(transactionManager);
		this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
		this.fingerprintKey = new SecretKeySpec(secrets.idempotencyFingerprintKey(environment), "HmacSHA256");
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

	/** The first run's outcome: its status for a success, or the refusal to throw again. */
	record Replay(int status, @Nullable UUID occurrenceId, @Nullable FulfilmentRefusalReplayException refusal)
			implements Start {

	}

	/**
	 * Starts a request with its key, in a transaction of its own.
	 * @throws FulfilmentIdempotencyInProgressException while the first request with the key runs
	 * @throws FulfilmentIdempotencyKeyReusedException if the key was used with another path or body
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
					throw new FulfilmentIdempotencyKeyReusedException();
				}
				if (row.done()) {
					return replay(row);
				}
				if (row.updatedAt().plus(this.properties.idempotencyInProgressLease()).isAfter(now)) {
					throw new FulfilmentIdempotencyInProgressException();
				}
				UUID attempt = UUID.randomUUID();
				this.keys.takeOver(row.id(), attempt, now);
				return new Run(row.id(), attempt);
			}
			existing.ifPresent(expired -> this.keys.delete(expired.id()));
			UUID attempt = UUID.randomUUID();
			UUID id = this.keys.insert(request.callerId(), request.operation(), request.key(), fingerprint, attempt,
					expiresAt, now).orElseThrow(FulfilmentIdempotencyInProgressException::new);
			schedulePurge(expiresAt);
			return new Run(id, attempt);
		}));
	}

	/**
	 * Keeps a success as the key's outcome, in the request's own transaction.
	 * @throws OptimisticLockingFailureException if a retry took the key over meanwhile
	 * @throws IllegalStateException outside a transaction
	 */
	void complete(Run run, int status, UUID occurrenceId) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("A key's success is kept in the request's transaction");
		}
		if (!this.keys.complete(run.keyId(), run.attempt(), status, occurrenceId, this.clock.instant())) {
			throw new OptimisticLockingFailureException("Idempotency key " + run.keyId() + " was taken over");
		}
	}

	/**
	 * After the request's transaction ended with a refusal: keeps a final refusal as the key's outcome,
	 * or forgets the key so its retry is decided afresh. In a transaction of its own; a failure here is
	 * logged and left to the lease.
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
		if (failure instanceof FulfilmentRefusalReplayException) {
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
		if (failure instanceof InvalidFulfilmentInputException invalid) {
			return invalid.errors()
				.stream()
				.map(error -> Map.of("pointer", error.pointer(), "code", error.code()))
				.toList();
		}
		return List.of();
	}

	private static Replay replay(KeyRow row) {
		int status = Objects.requireNonNull(row.responseStatus());
		if (row.occurrenceId() != null) {
			return new Replay(status, row.occurrenceId(), null);
		}
		List<Map<String, String>> errors = (row.problemErrors() != null)
				? ERRORS.readValue(row.problemErrors(), new TypeReference<List<Map<String, String>>>() {
				}) : List.of();
		return new Replay(status, null, new FulfilmentRefusalReplayException(status,
				Objects.requireNonNull(row.problemType()), Objects.requireNonNull(row.problemTitle()), errors));
	}

	/** One purge per market and hour in which keys expire, due at the end of that hour. */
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

}
