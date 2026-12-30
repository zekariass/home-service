package com.homeservice.api.shared.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/**
 * The website server's key (contract shared.yaml, {@code websiteServer}): kept only as a hash,
 * compared in constant time, two valid during a rotation, and production refusing to start without
 * one.
 */
class WebsiteServerKeysTests {

	/** Test values only, never used anywhere else (AGENTS.md rule 8). */
	static final String WEBSITE_KEY = "test-website-service-key-not-a-secret-00002";

	static final String OLD_WEBSITE_KEY = "test-website-service-key-not-a-secret-00001";

	@Test
	void theKeyIsCheckedAgainstItsHashesWithTwoValidDuringRotation() {
		WebsiteServerKeys keys = WebsiteServerKeys
			.load(new WebsiteServerProperties(sha256(WEBSITE_KEY), sha256(OLD_WEBSITE_KEY)), true);

		assertThat(keys.isValid(WEBSITE_KEY)).isTrue();
		assertThat(keys.isValid(OLD_WEBSITE_KEY)).isTrue();
		assertThat(keys.isValid(WEBSITE_KEY + "x")).isFalse();
		// The hash is not the key.
		assertThat(keys.isValid(sha256(WEBSITE_KEY))).isFalse();
		assertThat(keys.isValid("")).isFalse();
		assertThat(keys.isValid(null)).isFalse();
		assertThat(keys.isValid("x".repeat(WebsiteServerKeys.MAX_KEY_LENGTH + 1))).isFalse();
		assertThat(keys.toString()).isEqualTo("WebsiteServerKeys[hashes=2]");
	}

	@Test
	void productionRefusesToStartWithoutAHashAndElsewhereNoKeyIsValid() {
		assertThatIllegalStateException()
			.isThrownBy(() -> WebsiteServerKeys.load(new WebsiteServerProperties(null, " "), true))
			.withMessageContaining("service-key-hash");

		WebsiteServerKeys none = WebsiteServerKeys.load(new WebsiteServerProperties(null, null), false);
		assertThat(none.isValid(WEBSITE_KEY)).isFalse();
		assertThat(none.isValid("")).isFalse();
	}

	@Test
	void aMalformedHashIsRefused() {
		assertThatIllegalStateException()
			.isThrownBy(() -> WebsiteServerKeys.load(new WebsiteServerProperties("not-a-sha-256-hash", null), false))
			.withMessageNotContaining("not-a-sha-256-hash");
		assertThatIllegalStateException().isThrownBy(() -> WebsiteServerKeys
			.load(new WebsiteServerProperties(sha256(WEBSITE_KEY).toUpperCase(java.util.Locale.ROOT), null), false));
	}

	static String sha256(String value) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
