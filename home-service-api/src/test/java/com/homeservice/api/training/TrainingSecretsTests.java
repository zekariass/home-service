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

	/** Another fake key for tests only. */
	static final String OTHER_FAKE_KEY = Base64.getEncoder().encodeToString("j".repeat(32).getBytes());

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

	@Test
	void afterARotationFingerprintsOfThePreviousKeyStillMatchWhileItIsConfigured() {
		TrainingSecrets before = TrainingSecrets.load(properties("test-key-1", FAKE_KEY), false);
		byte[] made = before.fingerprint(Purpose.IDEMPOTENCY_REQUEST, "issueMyQuizAttempt\nm\n1");
		TrainingSecrets rotated = TrainingSecrets.load(
				new TrainingProperties("test-key-2", OTHER_FAKE_KEY, "test-key-1", FAKE_KEY, Duration.ofHours(24)), false);
		TrainingSecrets withoutPrevious = TrainingSecrets.load(properties("test-key-2", OTHER_FAKE_KEY), false);

		assertThat(rotated.keyId()).isEqualTo("test-key-2");
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, "issueMyQuizAttempt\nm\n1", made, "test-key-1"))
			.isTrue();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, "issueMyQuizAttempt\nm\n2", made, "test-key-1"))
			.isFalse();
		// The previous key's fingerprint never passes as the current key's.
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, "issueMyQuizAttempt\nm\n1", made, "test-key-2"))
			.isFalse();
		assertThat(withoutPrevious.matches(Purpose.IDEMPOTENCY_REQUEST, "issueMyQuizAttempt\nm\n1", made,
				"test-key-1")).isFalse();
		assertThat(rotated.toString()).doesNotContain(FAKE_KEY, OTHER_FAKE_KEY);
	}

	@Test
	void aFingerprintStoredWithAnUnknownKeyIdNeverMatches() {
		TrainingSecrets previous = TrainingSecrets.load(properties("test-key-1", FAKE_KEY), false);
		TrainingSecrets rotated = TrainingSecrets.load(
				new TrainingProperties("test-key-2", OTHER_FAKE_KEY, "test-key-1", FAKE_KEY, Duration.ofHours(24)), false);
		String value = "issueMyQuizAttempt\nm\n1";
		byte[] withCurrent = rotated.fingerprint(Purpose.IDEMPOTENCY_REQUEST, value);
		byte[] withPrevious = previous.fingerprint(Purpose.IDEMPOTENCY_REQUEST, value);

		// The right bytes under a key ID that is neither the current nor the previous one.
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withCurrent, "test-key-3")).isFalse();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withPrevious, "test-key-3")).isFalse();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withPrevious, "test-key-2")).isFalse();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withCurrent, null)).isFalse();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, null, "test-key-2")).isFalse();
		// Without a previous key configured, no other key ID matches either.
		assertThat(previous.matches(Purpose.IDEMPOTENCY_REQUEST, value, withPrevious, "test-key-3")).isFalse();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withCurrent, "test-key-2")).isTrue();
		assertThat(rotated.matches(Purpose.IDEMPOTENCY_REQUEST, value, withPrevious, "test-key-1")).isTrue();
	}

	@Test
	void thePreviousKeyNeedsItsOwnId() {
		assertThatThrownBy(() -> TrainingSecrets.load(
				new TrainingProperties("test-key-1", OTHER_FAKE_KEY, "test-key-1", FAKE_KEY, Duration.ofHours(24)), false))
			.isInstanceOf(IllegalStateException.class);
	}

	private static TrainingProperties properties(@Nullable String keyId, @Nullable String key) {
		return new TrainingProperties(keyId, key, null, null, Duration.ofHours(24));
	}

}
