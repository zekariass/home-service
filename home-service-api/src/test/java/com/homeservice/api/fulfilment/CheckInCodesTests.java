package com.homeservice.api.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * The check-in code and QR value (fulfilment.yaml CHECK-IN CODE): derived from the visit's seed with
 * the configured key, so neither is stored; four digits and a URL-safe value; compared exactly; and
 * no key in staging or production means no start.
 */
class CheckInCodesTests {

	static final String KEY = Base64.getEncoder().encodeToString("test-only-check-in-code-key-0123456789".getBytes());

	static final String OTHER_KEY = Base64.getEncoder()
		.encodeToString("another-test-check-in-code-key-0123456".getBytes());

	private final CheckInCodes codes = codes(KEY);

	@Test
	void theCodeIsFourDigitsAndTheQrValueUrlSafe() {
		byte[] seed = this.codes.newSeed();
		assertThat(seed).hasSize(CheckInCodes.SEED_BYTES);
		assertThat(this.codes.code(seed)).matches("^[0-9]{4}$");
		assertThat(this.codes.qrValue(seed)).matches("^[A-Za-z0-9_-]{22,64}$");
	}

	@Test
	void theSameSeedAndKeyGiveTheSameValuesAndAnotherKeyOthers() {
		byte[] seed = this.codes.newSeed();
		assertThat(this.codes.code(seed)).isEqualTo(codes(KEY).code(seed));
		assertThat(this.codes.qrValue(seed)).isEqualTo(codes(KEY).qrValue(seed));
		assertThat(codes(OTHER_KEY).qrValue(seed)).isNotEqualTo(this.codes.qrValue(seed));
	}

	@Test
	void codesSpreadOverTheWholeRange() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 2_000; i++) {
			seen.add(this.codes.code(this.codes.newSeed()));
		}
		// 2,000 draws from 10,000 values: about 1,813 distinct ones if uniform.
		assertThat(seen.size()).isGreaterThan(1_700);
		assertThat(seen).anyMatch(code -> code.startsWith("0"));
	}

	@Test
	void onlyTheExactValuesMatch() {
		byte[] seed = this.codes.newSeed();
		String code = this.codes.code(seed);
		String qr = this.codes.qrValue(seed);
		assertThat(this.codes.codeMatches(seed, code)).isTrue();
		assertThat(this.codes.codeMatches(seed, String.format("%04d", (Integer.parseInt(code) + 1) % 10_000))).isFalse();
		assertThat(this.codes.codeMatches(seed, code + "0")).isFalse();
		assertThat(this.codes.codeMatches(seed, qr)).isFalse();
		assertThat(this.codes.qrValueMatches(seed, qr)).isTrue();
		assertThat(this.codes.qrValueMatches(seed, code)).isFalse();
		assertThat(this.codes.qrValueMatches(seed, qr.substring(1))).isFalse();
	}

	@Test
	void aRotatedKeyStillAcceptsThePreviousKeysValuesAndShowsTheNewOnes() {
		byte[] seed = this.codes.newSeed();
		String before = this.codes.code(seed);
		String qrBefore = this.codes.qrValue(seed);
		CheckInCodes rotated = new CheckInCodes(new FulfilmentSecrets(OTHER_KEY, KEY, null, false),
				new MockEnvironment());
		assertThat(rotated.code(seed)).isEqualTo(codes(OTHER_KEY).code(seed));
		assertThat(rotated.qrValue(seed)).isNotEqualTo(qrBefore);
		assertThat(rotated.codeMatches(seed, before)).isTrue();
		assertThat(rotated.qrValueMatches(seed, qrBefore)).isTrue();
		assertThat(rotated.codeMatches(seed, rotated.code(seed))).isTrue();
		assertThat(rotated.qrValueMatches(seed, rotated.qrValue(seed))).isTrue();
		// Once the previous key is removed, its values no longer match.
		assertThat(codes(OTHER_KEY).qrValueMatches(seed, qrBefore)).isFalse();
		String third = Base64.getEncoder().encodeToString("a-third-test-check-in-code-key-0123456".getBytes());
		assertThat(new CheckInCodes(new FulfilmentSecrets(third, OTHER_KEY, null, false), new MockEnvironment())
			.qrValueMatches(seed, qrBefore)).isFalse();
		assertThatThrownBy(() -> new CheckInCodes(
				new FulfilmentSecrets(KEY, Base64.getEncoder().encodeToString(new byte[16]), null, false),
				new MockEnvironment()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("previous-check-in-code-key");
	}

	@Test
	void aMissingKeyIsRefusedInProductionAndGeneratedOnlyWhereAllowed() {
		MockEnvironment prod = new MockEnvironment();
		prod.setActiveProfiles("prod");
		assertThatThrownBy(() -> new CheckInCodes(new FulfilmentSecrets(null, null, null, true), prod))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("FULFILMENT_CHECK_IN_CODE_KEY");
		assertThatThrownBy(() -> new CheckInCodes(new FulfilmentSecrets(null, null, null, false), new MockEnvironment()))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new CheckInCodes(
				new FulfilmentSecrets(Base64.getEncoder().encodeToString(new byte[16]), null, null, false),
				new MockEnvironment()))
			.isInstanceOf(IllegalStateException.class);
		assertThat(new CheckInCodes(new FulfilmentSecrets(null, null, null, true), new MockEnvironment()).code(new byte[32]))
			.matches("^[0-9]{4}$");
	}

	@Test
	void theSecretsNeverShowInText() {
		assertThat(new FulfilmentSecrets(KEY, OTHER_KEY, KEY, false).toString()).doesNotContain(KEY).doesNotContain(OTHER_KEY);
		byte[] seed = this.codes.newSeed();
		CheckInCodeView view = new CheckInCodeView(this.codes.code(seed), this.codes.qrValue(seed),
				Instant.EPOCH, Instant.EPOCH, null, false);
		assertThat(view.toString()).doesNotContain(this.codes.qrValue(seed)).doesNotContain("code=" + view.code());
	}

	private static CheckInCodes codes(String key) {
		return new CheckInCodes(new FulfilmentSecrets(key, null, null, false), new MockEnvironment());
	}

}
