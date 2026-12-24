package com.homeservice.api.identity.otp;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.config.IdentitySecrets;

/**
 * Generates codes and keeps them only as an HMAC-SHA256 under a server-side key, bound to the
 * challenge ID. A stolen database therefore does not reveal codes: a 6-digit code has only a
 * million values, so a plain hash would be reversed at once, but the HMAC needs the key, which
 * lives in the secrets manager. Comparison runs in constant time.
 */
@Component
public class OtpHashing {

	private static final String ALGORITHM = "HmacSHA256";

	private final SecretKey key;

	private final SecureRandom random = new SecureRandom();

	public OtpHashing(IdentitySecrets secrets) {
		this.key = secrets.otpHashKey();
	}

	/** A uniformly random code of {@code length} decimal digits, leading zeros included. */
	public String generateCode(int length) {
		long bound = 1;
		for (int i = 0; i < length; i++) {
			bound *= 10;
		}
		String digits = Long.toString(random.nextLong(bound));
		return "0".repeat(length - digits.length()) + digits;
	}

	/** The stored form of a challenge's code: hex HMAC of the challenge ID and the code. */
	public String codeHash(UUID challengeId, String code) {
		return HexFormat.of().formatHex(mac(challengeId + ":" + code));
	}

	/** Whether {@code code} is the challenge's code, compared in constant time. */
	public boolean matches(UUID challengeId, String code, String storedHash) {
		byte[] expected = HexFormat.of().parseHex(storedHash);
		return MessageDigest.isEqual(expected, mac(challengeId + ":" + code));
	}

	/** A keyed pseudonym of a client address for rate-limit keys, so Redis never holds the address. */
	public String pseudonym(String clientAddress) {
		return HexFormat.of().formatHex(mac("client:" + clientAddress)).substring(0, 32);
	}

	private byte[] mac(String message) {
		try {
			Mac mac = Mac.getInstance(ALGORITHM);
			mac.init(key);
			return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is not available", ex);
		}
	}

}
