package com.homeservice.api.billing.payment.gateway;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC-SHA256 signatures and timestamp tolerance, for adapters whose gateway signs that way. */
public final class WebhookSignatures {

	private static final String HMAC = "HmacSHA256";

	private WebhookSignatures() {
	}

	/** The lower-case hex HMAC-SHA256 of {@code prefix} followed by {@code body}. */
	public static String hmacSha256Hex(byte[] secret, String prefix, byte[] body) {
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(new SecretKeySpec(secret, HMAC));
			mac.update(prefix.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(mac.doFinal(body));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available", ex);
		}
	}

	/** Compares two signatures in constant time, so the comparison leaks nothing about either. */
	public static boolean matches(String expected, String actual) {
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
				actual.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * @throws WebhookRejectedException if {@code signedAt} is further than {@code tolerance} from
	 * {@code receivedAt}, before or after: a replayed (or badly clocked) request
	 */
	public static void requireFresh(Instant signedAt, Instant receivedAt, Duration tolerance) {
		if (Duration.between(signedAt, receivedAt).abs().compareTo(tolerance) > 0) {
			throw new WebhookRejectedException("The webhook's signed timestamp is outside the tolerance");
		}
	}

}
