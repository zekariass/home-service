package com.homeservice.api.fulfilment;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * The visit's check-in code and QR value (fulfilment.yaml, CHECK-IN CODE; Design §6.5).
 * <p>
 * Neither is stored. A visit stores a 32-byte seed drawn from a cryptographically secure random
 * source when it is created; the 4-digit code and the QR value (192 bits, base64url) are derived from
 * it with HMAC-SHA256 under the check-in code key, a deployment secret
 * ({@link FulfilmentSecrets#checkInCodeKey}), each with its own label. So the database alone never
 * reveals a code, and every code is uniform over 0000 to 9999 (the bias of reducing 64 bits modulo
 * 10 000 is below 10<sup>-15</sup>). A value a provider sends is compared with the derived one in
 * constant time.
 * <p>
 * Codes and QR values are secrets: they are never logged, never put in an event, a timeline entry, an
 * audit detail, an idempotency record or an error message, and this class has no method that
 * returns one except {@link #code} and {@link #qrValue}, which only the recipient customer's read
 * calls.
 */
@Component
class CheckInCodes {

	static final int SEED_BYTES = 32;

	private static final byte[] CODE_LABEL = "home-service.fulfilment.check-in-code\0".getBytes(StandardCharsets.UTF_8);

	private static final byte[] QR_LABEL = "home-service.fulfilment.check-in-qr\0".getBytes(StandardCharsets.UTF_8);

	private static final int QR_BYTES = 24;

	private final SecretKeySpec key;

	private final SecureRandom random = new SecureRandom();

	CheckInCodes(FulfilmentSecrets secrets, Environment environment) {
		this.key = new SecretKeySpec(secrets.checkInCodeKey(environment), "HmacSHA256");
	}

	/** A new visit's seed. */
	byte[] newSeed() {
		byte[] seed = new byte[SEED_BYTES];
		this.random.nextBytes(seed);
		return seed;
	}

	/** The visit's 4-digit code. */
	String code(byte[] seed) {
		long value = ByteBuffer.wrap(mac(CODE_LABEL, seed), 0, Long.BYTES).getLong();
		return String.format("%04d", Long.remainderUnsigned(value, 10_000L));
	}

	/** The visit's QR value, base64url without padding. */
	String qrValue(byte[] seed) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(mac(QR_LABEL, seed), QR_BYTES));
	}

	/** Whether the code a provider sent is the visit's, compared in constant time. */
	boolean codeMatches(byte[] seed, String candidate) {
		return MessageDigest.isEqual(code(seed).getBytes(StandardCharsets.US_ASCII),
				candidate.getBytes(StandardCharsets.US_ASCII));
	}

	/** Whether the QR value a provider sent is the visit's, compared in constant time. */
	boolean qrValueMatches(byte[] seed, String candidate) {
		return MessageDigest.isEqual(qrValue(seed).getBytes(StandardCharsets.US_ASCII),
				candidate.getBytes(StandardCharsets.US_ASCII));
	}

	private byte[] mac(byte[] label, byte[] seed) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(this.key);
			mac.update(label);
			return mac.doFinal(seed);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is not available", ex);
		}
	}

}
