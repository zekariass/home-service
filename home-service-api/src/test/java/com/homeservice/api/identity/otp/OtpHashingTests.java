package com.homeservice.api.identity.otp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.homeservice.api.identity.config.IdentitySecrets;

/** Codes are random digits and are kept only as a keyed hash bound to their challenge. */
class OtpHashingTests {

	static final String KEY = Base64.getEncoder().encodeToString("an-obviously-fake-test-hash-key-0001".getBytes());

	static final String OTHER_KEY = Base64.getEncoder().encodeToString("an-obviously-fake-test-hash-key-0002".getBytes());

	private final OtpHashing hashing = hashing(KEY);

	@Test
	void codesHaveTheConfiguredNumberOfDigitsIncludingLeadingZeros() {
		Set<String> codes = new HashSet<>();
		IntStream.range(0, 2000).forEach(i -> codes.add(hashing.generateCode(6)));

		assertThat(codes).allMatch(code -> code.matches("\\d{6}"));
		assertThat(codes).hasSizeGreaterThan(1900);
		assertThat(codes).anyMatch(code -> code.startsWith("0"));
		assertThat(hashing.generateCode(8)).matches("\\d{8}");
	}

	@Test
	void theStoredHashMatchesOnlyTheRightCodeForTheRightChallenge() {
		UUID challenge = UUID.randomUUID();
		String stored = hashing.codeHash(challenge, "123456");

		assertThat(stored).matches("[0-9a-f]{64}").doesNotContain("123456");
		assertThat(hashing.matches(challenge, "123456", stored)).isTrue();
		assertThat(hashing.matches(challenge, "123457", stored)).isFalse();
		assertThat(hashing.matches(UUID.randomUUID(), "123456", stored)).isFalse();
	}

	@Test
	void theHashNeedsTheServerKey() {
		UUID challenge = UUID.randomUUID();

		assertThat(hashing(OTHER_KEY).codeHash(challenge, "123456")).isNotEqualTo(hashing.codeHash(challenge, "123456"));
		assertThat(hashing(OTHER_KEY).matches(challenge, "123456", hashing.codeHash(challenge, "123456"))).isFalse();
	}

	@Test
	void clientPseudonymsAreStableAndHideTheAddress() {
		String pseudonym = hashing.pseudonym("192.0.2.10");

		assertThat(pseudonym).hasSize(32).doesNotContain("192").isEqualTo(hashing.pseudonym("192.0.2.10"));
		assertThat(hashing.pseudonym("192.0.2.11")).isNotEqualTo(pseudonym);
	}

	private static OtpHashing hashing(String key) {
		return new OtpHashing(IdentitySecrets.load(null, null, key, true));
	}

}
