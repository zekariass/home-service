package com.homeservice.api.identity.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Secrets come from configuration; throwaway ones are generated only where that is allowed (the
 * local and test profiles), and weak or malformed ones are refused without echoing them.
 */
class IdentitySecretsTests {

	static final String HASH_KEY = Base64.getEncoder().encodeToString(new byte[32]);

	static String pem2048;

	static String pem1024;

	@BeforeAll
	static void generateKeys() throws GeneralSecurityException {
		pem2048 = pem(rsa(2048));
		pem1024 = pem(rsa(1024));
	}

	@Test
	void missingSecretsAreGeneratedWhenAllowed() {
		IdentitySecrets secrets = IdentitySecrets.load(null, null, null, true);

		assertThat(secrets.publicKey().getModulus().bitLength()).isGreaterThanOrEqualTo(2048);
		assertThat(secrets.keyId()).startsWith("generated-");
		assertThat(secrets.otpHashKey().getEncoded()).hasSizeGreaterThanOrEqualTo(32);
	}

	@Test
	void missingSecretsAreRefusedWhenGenerationIsNotAllowed() {
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(null, null, HASH_KEY, false))
			.withMessageContaining("IDENTITY_TOKEN_SIGNING_KEY");
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(" ", null, HASH_KEY, false))
			.withMessageContaining("IDENTITY_TOKEN_SIGNING_KEY");
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(pem2048, null, null, false))
			.withMessageContaining("IDENTITY_OTP_HASH_KEY");
	}

	@Test
	void aConfiguredKeyIsUsedWithAKeyIdDerivedFromIt() {
		IdentitySecrets secrets = IdentitySecrets.load(pem2048, null, HASH_KEY, false);
		IdentitySecrets again = IdentitySecrets.load(pem2048, "", HASH_KEY, false);

		assertThat(secrets.publicKey().getModulus().bitLength()).isEqualTo(2048);
		assertThat(secrets.keyId()).hasSize(16).isEqualTo(again.keyId());
		assertThat(IdentitySecrets.load(pem2048, "key-2026-12", HASH_KEY, false).keyId()).isEqualTo("key-2026-12");
	}

	@Test
	void weakOrMalformedSecretsAreRefusedWithoutEchoingThem() {
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(pem1024, null, HASH_KEY, false))
			.withMessageContaining("2048");
		String malformed = "-----BEGIN PRIVATE KEY-----\nbm90LWEta2V5\n-----END PRIVATE KEY-----";
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(malformed, null, HASH_KEY, false))
			.withMessageNotContaining("bm90LWEta2V5");
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(pem2048, null, "not base64!", false))
			.withMessageContaining("Base64");
		String shortKey = Base64.getEncoder().encodeToString(new byte[31]);
		assertThatIllegalStateException().isThrownBy(() -> IdentitySecrets.load(pem2048, null, shortKey, false))
			.withMessageContaining("32 bytes");
	}

	@Test
	void theTextFormHasNoSecret() {
		IdentitySecrets secrets = IdentitySecrets.load(pem2048, null, HASH_KEY, false);

		assertThat(secrets.toString()).isEqualTo("IdentitySecrets[keyId=" + secrets.keyId() + "]");
	}

	private static KeyPair rsa(int bits) throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(bits);
		return generator.generateKeyPair();
	}

	private static String pem(KeyPair pair) {
		return "-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";
	}

}
