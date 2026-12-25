package com.homeservice.api.billing.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/**
 * The payment secrets (contract billing.yaml, "PAYMENT-LINK TOKEN"): keys from configuration, never
 * shown, a key ID for rotation, the website server's key kept as a hash and compared in constant
 * time, and production refusing to start without them.
 */
class PaymentSecretsTests {

	/** Test values only, never used anywhere else (AGENTS.md rule 8). */
	static final String KEY = Base64.getEncoder()
		.encodeToString("test-payment-token-key-not-a-secret-0001".getBytes(StandardCharsets.UTF_8));

	static final String OLD_KEY = Base64.getEncoder()
		.encodeToString("test-payment-token-key-not-a-secret-0000".getBytes(StandardCharsets.UTF_8));

	static final String WEBSITE_KEY = "test-website-service-key-not-a-secret-00002";

	static final String OLD_WEBSITE_KEY = "test-website-service-key-not-a-secret-00001";

	@Test
	void productionRefusesMissingOrGeneratedSecrets() {
		assertThatIllegalStateException().isThrownBy(() -> load(secrets(null, null, hash(WEBSITE_KEY), true), true))
			.withMessageContaining("local development and tests only");
		assertThatIllegalStateException().isThrownBy(() -> load(secrets(null, null, hash(WEBSITE_KEY), false), true))
			.withMessageContaining("token-key");
		assertThatIllegalStateException().isThrownBy(() -> load(secrets("k-2029", KEY, null, false), true))
			.withMessageContaining("website-service-key");
		assertThatIllegalStateException()
			.isThrownBy(() -> PaymentSecrets.load(secrets("k-2029", KEY, hash(WEBSITE_KEY), false), payments(null),
					true))
			.withMessageContaining("website-base-url");
		// A link carries a bearer token: production never builds http links.
		assertThatIllegalStateException()
			.isThrownBy(() -> PaymentSecrets.load(secrets("k-2029", KEY, hash(WEBSITE_KEY), false),
					payments(URI.create("http://www.example.test")), true))
			.withMessageContaining("https");
		assertThat(PaymentSecrets.load(secrets(null, null, null, true), payments(URI.create("http://localhost:3000")),
				false)
			.currentKeyId()).startsWith("generated-");
		assertThat(load(secrets("k-2029", KEY, hash(WEBSITE_KEY), false), true).currentKeyId()).isEqualTo("k-2029");
		// Outside production a throwaway key may be generated, but only when asked for.
		assertThat(load(secrets(null, null, null, true), false).currentKeyId()).startsWith("generated-");
		assertThatIllegalStateException().isThrownBy(() -> load(secrets(null, null, null, false), false));
	}

	@Test
	void malformedSecretsAreRefused() {
		assertThatIllegalStateException().isThrownBy(() -> load(secrets("k-2029", "c2hvcnQ=", null, false), false));
		assertThatIllegalStateException().isThrownBy(() -> load(secrets("k 2029", KEY, null, false), false));
		assertThatIllegalStateException()
			.isThrownBy(() -> load(secrets("k-2029", KEY, "not-a-sha-256-hash", false), false));
		assertThatIllegalStateException().isThrownBy(() -> load(
				new PaymentSecretsProperties("k-2029", KEY, "k-2029", OLD_KEY, null, null, false), false));
	}

	@Test
	void keysAreNeverShownAndTheirIdsAllowRotation() {
		PaymentSecrets rotated = load(
				new PaymentSecretsProperties("k-2029", KEY, "k-2028", OLD_KEY, hash(WEBSITE_KEY), null, false), false);
		PaymentSecrets before = load(new PaymentSecretsProperties("k-2028", OLD_KEY, null, null, null, null, false),
				false);

		assertThat(rotated.toString()).doesNotContain(KEY).doesNotContain(OLD_KEY).contains("k-2029", "k-2028");
		assertThat(rotated.keyIds()).containsExactly("k-2029", "k-2028");
		// A value hashed before the rotation is found under the previous key's ID.
		byte[] earlier = before.hmac(PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, "token");
		assertThat(rotated.hmac("k-2028", PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, "token")).hasValue(earlier);
		assertThat(rotated.hmac(PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, "token")).isNotEqualTo(earlier);
		assertThat(rotated.hmac("k-2027", PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, "token")).isEmpty();
		// Each purpose has its own key: a token's hash is not a phone number's or a fingerprint's.
		assertThat(rotated.hmac(PaymentSecrets.Purpose.PHONE_NUMBER, "token"))
			.isNotEqualTo(rotated.hmac(PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, "token"));
	}

	@Test
	void theWebsiteServiceKeyIsCheckedAgainstItsHashesWithTwoValidDuringRotation() {
		PaymentSecrets secrets = load(new PaymentSecretsProperties("k-2029", KEY, null, null, hash(WEBSITE_KEY),
				hash(OLD_WEBSITE_KEY), false), false);

		assertThat(secrets.isWebsiteServiceKey(WEBSITE_KEY)).isTrue();
		assertThat(secrets.isWebsiteServiceKey(OLD_WEBSITE_KEY)).isTrue();
		assertThat(secrets.isWebsiteServiceKey(WEBSITE_KEY + "x")).isFalse();
		assertThat(secrets.isWebsiteServiceKey(hash(WEBSITE_KEY))).isFalse();
		assertThat(secrets.isWebsiteServiceKey("")).isFalse();
		assertThat(secrets.isWebsiteServiceKey(null)).isFalse();
		assertThat(load(secrets("k-2029", KEY, null, false), false).isWebsiteServiceKey(WEBSITE_KEY)).isFalse();
	}

	private static PaymentSecrets load(PaymentSecretsProperties properties, boolean production) {
		return PaymentSecrets.load(properties, payments(URI.create("https://www.example.test")), production);
	}

	private static PaymentSecretsProperties secrets(@Nullable String keyId, @Nullable String key,
			@Nullable String websiteHash, boolean generate) {
		return new PaymentSecretsProperties(keyId, key, null, null, websiteHash, null, generate);
	}

	private static PaymentProperties payments(@Nullable URI websiteBaseUrl) {
		return new PaymentProperties(Duration.ofHours(24), 10, Duration.ofMinutes(5), DataSize.ofKilobytes(64), Map.of(),
				PaymentPropertiesTests.CHECKOUT, new PaymentProperties.Links(Duration.ofHours(72), 5, 6, 2,
						Duration.ofHours(24), 30, 600, 100, websiteBaseUrl));
	}

	static String hash(String value) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
