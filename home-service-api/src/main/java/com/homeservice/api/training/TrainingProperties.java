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
 * @param previousFingerprintKeyId during a rotation, the ID of the previous key
 * @param previousFingerprintKey during a rotation, the previous key
 * ({@code TRAINING_PREVIOUS_FINGERPRINT_KEY}): fingerprints made with it still match, so retries
 * and resends made before the rotation are still recognised
 * @param idempotencyKeyRetention how long a request's Idempotency-Key replays its first answer.
 * OPEN-QUESTION (P1.T0-C, Q13; https://github.com/zekariass/home-service/pull/94): no shared
 * Idempotency-Key convention is merged. ILLUSTRATIVE placeholder: 24 hours, fulfilment's
 * {@code idempotencyKeyRetentionHours}.
 */
@ConfigurationProperties("home-service.training")
public record TrainingProperties(@Nullable String fingerprintKeyId, @Nullable String fingerprintKey,
		@Nullable String previousFingerprintKeyId, @Nullable String previousFingerprintKey,
		@DefaultValue("24h") Duration idempotencyKeyRetention) {

	@Override
	public String toString() {
		return "TrainingProperties[fingerprintKeyId=" + this.fingerprintKeyId + ", previousFingerprintKeyId="
				+ this.previousFingerprintKeyId + ", idempotencyKeyRetention=" + this.idempotencyKeyRetention + "]";
	}

}
