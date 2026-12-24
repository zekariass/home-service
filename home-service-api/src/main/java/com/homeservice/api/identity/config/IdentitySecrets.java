package com.homeservice.api.identity.config;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The identity module's secrets: the RSA key pair that signs access tokens and the HMAC key for
 * OTP codes and client addresses. In staging and prod both come from the secrets manager. In the
 * local and test profiles, when none is configured, throwaway ones are generated at start-up, so
 * tokens do not survive a restart there. Secrets never appear in logs or in {@link #toString}.
 */
public final class IdentitySecrets {

	static final int MIN_RSA_BITS = 2048;

	static final int MIN_HASH_KEY_BYTES = 32;

	private static final Logger log = LoggerFactory.getLogger(IdentitySecrets.class);

	private final RSAPublicKey publicKey;

	private final RSAPrivateKey privateKey;

	private final String keyId;

	private final SecretKey otpHashKey;

	private IdentitySecrets(RSAPublicKey publicKey, RSAPrivateKey privateKey, String keyId, SecretKey otpHashKey) {
		this.publicKey = publicKey;
		this.privateKey = privateKey;
		this.keyId = keyId;
		this.otpHashKey = otpHashKey;
	}

	/**
	 * Reads the configured secrets, or generates the missing ones when {@code generateIfMissing}.
	 * @throws IllegalStateException if a secret is missing and may not be generated, or is too weak
	 */
	public static IdentitySecrets load(@Nullable String signingKeyPem, @Nullable String signingKeyId,
			@Nullable String otpHashKeyBase64, boolean generateIfMissing) {
		RSAPrivateCrtKey privateKey;
		String keyId;
		if (isBlank(signingKeyPem)) {
			requireGenerationAllowed(generateIfMissing, "home-service.identity.tokens.signing-key (IDENTITY_TOKEN_SIGNING_KEY)");
			privateKey = generateRsaKey();
			keyId = "generated-" + UUID.randomUUID();
			log.warn("No token signing key configured: generated a throwaway one. Access tokens will not survive a restart.");
		}
		else {
			privateKey = parsePrivateKey(signingKeyPem);
			keyId = isBlank(signingKeyId) ? derivedKeyId(privateKey) : signingKeyId;
		}
		if (privateKey.getModulus().bitLength() < MIN_RSA_BITS) {
			throw new IllegalStateException("The token signing key must be an RSA key of at least " + MIN_RSA_BITS + " bits");
		}
		byte[] hashKey;
		if (isBlank(otpHashKeyBase64)) {
			requireGenerationAllowed(generateIfMissing, "home-service.identity.otp.hash-key (IDENTITY_OTP_HASH_KEY)");
			hashKey = new byte[MIN_HASH_KEY_BYTES];
			new SecureRandom().nextBytes(hashKey);
			log.warn("No OTP hash key configured: generated a throwaway one. Pending codes will not survive a restart.");
		}
		else {
			try {
				hashKey = Base64.getDecoder().decode(otpHashKeyBase64.strip());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalStateException("The OTP hash key is not valid Base64");
			}
		}
		if (hashKey.length < MIN_HASH_KEY_BYTES) {
			throw new IllegalStateException("The OTP hash key must be at least " + MIN_HASH_KEY_BYTES + " bytes");
		}
		return new IdentitySecrets(publicKeyOf(privateKey), privateKey, keyId, new SecretKeySpec(hashKey, "HmacSHA256"));
	}

	public RSAPublicKey publicKey() {
		return publicKey;
	}

	public RSAPrivateKey privateKey() {
		return privateKey;
	}

	public String keyId() {
		return keyId;
	}

	public SecretKey otpHashKey() {
		return otpHashKey;
	}

	@Override
	public String toString() {
		return "IdentitySecrets[keyId=" + keyId + "]";
	}

	private static void requireGenerationAllowed(boolean generateIfMissing, String setting) {
		if (!generateIfMissing) {
			throw new IllegalStateException("Missing secret " + setting + ": supply it from the secrets manager");
		}
	}

	private static RSAPrivateCrtKey generateRsaKey() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(MIN_RSA_BITS);
			KeyPair pair = generator.generateKeyPair();
			return (RSAPrivateCrtKey) pair.getPrivate();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Cannot generate an RSA key", ex);
		}
	}

	private static RSAPrivateCrtKey parsePrivateKey(String pem) {
		String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
			.replace("-----END PRIVATE KEY-----", "")
			.replaceAll("\\s", "");
		try {
			byte[] der = Base64.getDecoder().decode(base64);
			if (KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)) instanceof RSAPrivateCrtKey key) {
				return key;
			}
		}
		catch (IllegalArgumentException | GeneralSecurityException ex) {
			// Fall through: the message must not echo any part of the key.
		}
		throw new IllegalStateException("The token signing key is not an RSA private key in PKCS#8 PEM format");
	}

	private static RSAPublicKey publicKeyOf(RSAPrivateCrtKey privateKey) {
		try {
			return (RSAPublicKey) KeyFactory.getInstance("RSA")
				.generatePublic(new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Cannot derive the token verification key", ex);
		}
	}

	/** A stable key ID: the start of the SHA-256 of the public modulus, so it changes when the key does. */
	private static String derivedKeyId(RSAPrivateCrtKey privateKey) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
				.digest(privateKey.getModulus().toString(16).getBytes(StandardCharsets.US_ASCII));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 16);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static boolean isBlank(@Nullable String value) {
		return value == null || value.isBlank();
	}

}
