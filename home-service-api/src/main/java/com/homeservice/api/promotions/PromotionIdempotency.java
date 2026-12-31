package com.homeservice.api.promotions;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.promotions.PromotionsSecrets.Purpose;
import com.homeservice.api.promotions.persistence.PromotionIdempotencyKeys;
import com.homeservice.api.promotions.persistence.PromotionIdempotencyKeys.StoredKey;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Idempotency-Keys of the promotions operations that carry one ({@code createAdminPromotion};
 * fulfilment.yaml IdempotencyKey), as the training module's. A key is scoped to the market, the
 * operation and the caller. The server keeps an HMAC fingerprint of the request
 * ({@link PromotionsSecrets}), never the request, and the first request's final answer: a retry
 * with the same key and fingerprint gets it again (a success as the record is now, a refusal as
 * {@link PromotionRefusalReplayException}); the same key with another request gets 422
 * {@code idempotency-key-reused}.
 * <p>
 * Kept: a success, and a refusal with a 4xx status, except a 429 and a 409
 * {@code concurrent-change}. Not kept, so the retry is decided afresh: those, and every 5xx.
 * <p>
 * Everything happens in the request's own transaction, under an advisory lock on the key
 * ({@link #lock}): the key and the answer commit together, and a retry that arrives while the first
 * request runs waits for it and then gets its answer. Expired keys are deleted by an hourly timer
 * per market ({@link #PURGE_ACTION}).
 */
@Component
class PromotionIdempotency {

	/** The timer that deletes a market's expired keys, one per hour in which keys expire. */
	static final String PURGE_ACTION = "promotions.idempotency-purge";

	static final String PURGE_TARGET_TYPE = "promotions.idempotency-keys";

	private static final String CONCURRENT_CHANGE = "urn:home-service:problem:concurrent-change";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final PromotionIdempotencyKeys keys;

	private final PromotionsSecrets secrets;

	private final PromotionsProperties properties;

	private final Timers timers;

	PromotionIdempotency(PromotionIdempotencyKeys keys, PromotionsSecrets secrets, PromotionsProperties properties, Timers timers) {
		this.keys = keys;
		this.secrets = secrets;
		this.properties = properties;
		this.timers = timers;
	}

	/**
	 * One request with a key.
	 * @param request the request's canonical form, which the fingerprint covers
	 */
	record Request(String operation, String caller, String key, String request) {

	}

	/** The first answer of a request with the key: the record it created, or the refusal it got. */
	record Answer(@Nullable UUID resultId, @Nullable PromotionRefusalReplayException refusal) {

	}

	/** Serialises the requests with the key until the transaction ends. Call it first. */
	void lock(Request request) {
		this.keys.lock(request.operation(), request.caller(), request.key());
	}

	/**
	 * The first answer for the key, if there is one and the key has not expired; in the request's
	 * transaction, which then holds the key's row.
	 * @throws PromotionIdempotencyKeyReusedException if the key was used with another request
	 */
	Optional<Answer> find(Request request, Instant now) {
		Optional<StoredKey> stored = this.keys.find(request.operation(), request.caller(), request.key(), now);
		if (stored.isEmpty()) {
			return Optional.empty();
		}
		StoredKey key = stored.get();
		if (!this.secrets.matches(Purpose.IDEMPOTENCY_REQUEST, request.request(), key.fingerprint(),
				key.fingerprintKeyId())) {
			throw new PromotionIdempotencyKeyReusedException();
		}
		String refusal = key.refusal();
		return Optional.of((refusal != null) ? new Answer(null, replay(refusal))
				: new Answer(Objects.requireNonNull(key.resultId(), "A stored key has an answer"), null));
	}

	/** Keeps the record a request created as its key's answer, in the request's transaction. */
	void succeeded(Request request, UUID resultId, Instant now) {
		store(request, resultId, null, now);
	}

	/**
	 * Keeps a refusal as the key's answer, in the request's transaction, when it is a final one.
	 * @return whether it was kept
	 */
	boolean refused(Request request, RuntimeException refusal, Instant now) {
		Optional<String> kept = kept(refusal);
		kept.ifPresent(json -> store(request, null, json, now));
		return kept.isPresent();
	}

	/** Deletes the current market's expired keys (the purge timer's work, in its transaction). */
	int purge(Instant now) {
		return this.keys.purgeExpired(now);
	}

	/** The refusal a failure is kept as (JSON), or empty when it is not kept. */
	static Optional<String> kept(RuntimeException failure) {
		ProblemDetail problem;
		if (failure instanceof ErrorResponse response) {
			problem = response.getBody();
		}
		else {
			ResponseStatus declared = AnnotatedElementUtils.findMergedAnnotation(failure.getClass(),
					ResponseStatus.class);
			if (declared == null) {
				return Optional.empty();
			}
			problem = ProblemDetail.forStatus(declared.code());
			if (StringUtils.hasText(declared.reason())) {
				problem.setDetail(declared.reason());
			}
		}
		int status = problem.getStatus();
		URI declaredType = problem.getType();
		String type = (declaredType != null) ? declaredType.toString() : "about:blank";
		if (status < 400 || status >= 500 || status == HttpStatus.TOO_MANY_REQUESTS.value()
				|| (status == HttpStatus.CONFLICT.value() && CONCURRENT_CHANGE.equals(type))) {
			return Optional.empty();
		}
		Map<String, Object> stored = new LinkedHashMap<>();
		stored.put("status", status);
		stored.put("type", type);
		stored.put("title", Objects.requireNonNullElse(problem.getTitle(), HttpStatus.valueOf(status).getReasonPhrase()));
		if (problem.getDetail() != null) {
			stored.put("detail", problem.getDetail());
		}
		if (problem.getProperties() != null && !problem.getProperties().isEmpty()) {
			stored.put("properties", problem.getProperties());
		}
		return Optional.of(JSON.writeValueAsString(stored));
	}

	static PromotionRefusalReplayException replay(String json) {
		Map<String, Object> stored = JSON.readValue(json, new TypeReference<Map<String, Object>>() {
		});
		int status = ((Number) Objects.requireNonNull(stored.get("status"))).intValue();
		ProblemDetail problem = ProblemDetail.forStatus(HttpStatusCode.valueOf(status));
		problem.setType(URI.create((String) Objects.requireNonNull(stored.get("type"))));
		problem.setTitle((String) stored.get("title"));
		problem.setDetail((String) stored.get("detail"));
		if (stored.get("properties") instanceof Map<?, ?> properties) {
			properties.forEach((name, value) -> problem.setProperty(String.valueOf(name), value));
		}
		return new PromotionRefusalReplayException(problem);
	}

	private void store(Request request, @Nullable UUID resultId, @Nullable String refusal, Instant now) {
		Instant expiresAt = now.plus(this.properties.idempotencyKeyRetention());
		this.keys.store(request.operation(), request.caller(), request.key(),
				this.secrets.fingerprint(Purpose.IDEMPOTENCY_REQUEST, request.request()), this.secrets.keyId(), resultId,
				refusal, now, expiresAt);
		schedulePurge(expiresAt);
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

	/** Deletes the market's expired keys, in the timer's market and transaction. */
	@Component
	static class PurgeHandler implements TimerHandler {

		private final PromotionIdempotency idempotency;

		private final PromotionRecords records;

		PurgeHandler(PromotionIdempotency idempotency, PromotionRecords records) {
			this.idempotency = idempotency;
			this.records = records;
		}

		@Override
		public String action() {
			return PURGE_ACTION;
		}

		@Override
		public void handle(Timer timer) {
			this.idempotency.purge(this.records.now());
		}

	}

}
