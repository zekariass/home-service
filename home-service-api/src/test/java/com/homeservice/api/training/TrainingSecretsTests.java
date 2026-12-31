package com.homeservice.api.training;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Base64;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.homeservice.api.training.TrainingSecrets.Purpose;

/** {@link TrainingSecrets}: fail closed outside development, and one key per purpose. */
class TrainingSecretsTests {

	/** A fake key for tests only: 32 bytes of a repeated letter, never a real secret. */
	static final String FAKE_KEY = Base64.getEncoder().encodeToString("k".repeat(32).getBytes());

	@Test
	void outsideDevelopmentAMissingKeyStopsTheStart() {
		assertThatThrownBy(() -> TrainingSecrets.load(properties(null, null), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("TRAINING_FINGERPRINT_KEY");
	}

	@Test
	void inDevelopmentAMissingKeyIsReplacedByAThrowawayOne() {
		TrainingSecrets secrets = TrainingSecrets.load(properties(null, null), true);

		assertThat(secrets.keyId()).startsWith("generated-");
	}

	@Test
	void aShortOrMalformedKeyIsRefused() {
		String shortKey = Base64.getEncoder().encodeToString("k".repeat(31).getBytes());

		assertThatThrownBy(() -> TrainingSecrets.load(properties("test-key-1", shortKey), false))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> TrainingSecrets.load(properties("test-key-1", "not base64!"), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("not base64");
		assertThatThrownBy(() -> TrainingSecrets.load(properties("bad id!", FAKE_KEY), false))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aFingerprintMatchesOnlyItsValueItsPurposeAndItsKey() {
		TrainingSecrets secrets = TrainingSecrets.load(properties("test-key-1", FAKE_KEY), false);
		byte[] fingerprint = secrets.fingerprint(Purpose.QUIZ_SUBMISSION, "language=en;answers=q-1=a");

		assertThat(secrets.matches(Purpose.QUIZ_SUBMISSION, "language=en;answers=q-1=a", fingerprint, "test-key-1"))
			.isTrue();
		assertThat(secrets.matches(Purpose.QUIZ_SUBMISSION, "language=en;answers=q-1=b", fingerprint, "test-key-1"))
			.isFalse();
		assertThat(secrets.matches(Purpose.IDEMPOTENCY_REQUEST, "language=en;answers=q-1=a", fingerprint,
				"test-key-1")).isFalse();
		assertThat(secrets.matches(Purpose.QUIZ_SUBMISSION, "language=en;answers=q-1=a", fingerprint, "test-key-0"))
			.isFalse();
		assertThat(secrets.toString()).doesNotContain(FAKE_KEY);
	}

	private static TrainingProperties properties(@Nullable String keyId, @Nullable String key) {
		return new TrainingProperties(keyId, key, Duration.ofHours(24));
	}

}
