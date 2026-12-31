package com.homeservice.api.training;

import java.time.Duration;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Training module settings ({@code home-service.training}). The quiz settings themselves are
 * market configuration, seeded by migration (training.yaml TrainingSettings).
 * @param fingerprintKeyId the ID of the fingerprint key, recorded with every fingerprint
 * @param fingerprintKey at least 32 random bytes, Base64, from the secrets manager
 * ({@code TRAINING_FINGERPRINT_KEY}): the server secret of the HMAC fingerprints of quiz
 * submissions and Idempotency-Key requests (training.yaml "QUIZZES", "Retries"). Required in
 * staging and production; the local and test profiles generate a throwaway one when it is absent.
 * @param idempotencyKeyRetention how long a request's Idempotency-Key replays its first answer.
 * OPEN-QUESTION (P1.T0-C, Q13; https://github.com/zekariass/home-service/pull/94): no shared
 * Idempotency-Key convention is merged. ILLUSTRATIVE placeholder: 24 hours, fulfilment's
 * {@code idempotencyKeyRetentionHours}.
 */
@ConfigurationProperties("home-service.training")
public record TrainingProperties(@Nullable String fingerprintKeyId, @Nullable String fingerprintKey,
		@DefaultValue("24h") Duration idempotencyKeyRetention) {

	@Override
	public String toString() {
		return "TrainingProperties[fingerprintKeyId=" + this.fingerprintKeyId + ", idempotencyKeyRetention="
				+ this.idempotencyKeyRetention + "]";
	}

}
