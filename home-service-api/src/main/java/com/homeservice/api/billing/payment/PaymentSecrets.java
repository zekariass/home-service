package com.homeservice.api.billing.payment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The payment module's keys (contract {@code billing.yaml}, "PAYMENT-LINK TOKEN"): the server keys
 * under which payment-link tokens, idempotency fingerprints and other identifiers are stored only
 * as HMAC-SHA256 values, and the hashes of the website server's {@code X-Service-Key}.
 * <p>
 * Each purpose has its own key, derived from the configured key with HMAC-SHA256 over the purpose's
 * name, so a value computed for one purpose is never valid for another. Every stored value records
 * the ID of the key it was computed with, and two keys can be configured at once, so keys can be
 * rotated: values made with the previous key are still found while it is configured.
 * <p>
 * <b>Fail closed.</b> In staging and production the API refuses to start without a token key, without
 * a website-server key hash, or without the website's base URL. Only the local and test profiles
 * may generate a throwaway token key (then links do not survive a restart), and without a website
 * key hash there every {@code X-Client-IP} is ignored. Nothing here is ever logged, and
 * {@link #toString} names the key IDs only.
 */
public final class PaymentSecrets {

	/** What a derived key is for. */
	public enum Purpose {

		/** A payment link's token, stored as this HMAC. */
		PAYMENT_LINK_TOKEN("payment-link-token"),

		/** The fingerprint of a request body kept with its Idempotency-Key. */
		IDEMPOTENCY_FINGERPRINT("idempotency-fingerprint"),

		/** The pseudonym of a phone number, to count prompts without storing the number. */
		PHONE_NUMBER("phone-number"),

		/** The pseudonym of a rate-limited client (an IP address, a customer, a link). */
		RATE_LIMIT("rate-limit");

		private final String label;

		Purpose(String label) {
			this.label = label;
		}

	}

	static final int MIN_KEY_BYTES = 32;

	private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,39}");

	private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

	private static final Logger log = LoggerFactory.getLogger(PaymentSecrets.class);

	private final List<Key> keys;

	private final List<byte[]> websiteKeyHashes;

	private PaymentSecrets(List<Key> keys, List<byte[]> websiteKeyHashes) {
		this.keys = List.copyOf(keys);
		this.websiteKeyHashes = List.copyOf(websiteKeyHashes);
	}

	/**
	 * Reads the configured secrets.
	 * @param production whether the staging or prod profile is active, or neither local nor test is:
	 * then nothing may be missing or generated
	 * @throws IllegalStateException if a secret is missing and may not be generated, or is malformed
	 */
	public static PaymentSecrets load(PaymentSecretsProperties properties, PaymentProperties payments,
			boolean production) {
		boolean generate = properties.generateMissing() && !production;
		if (properties.generateMissing() && production) {
			// Refused outright, rather than ignored, so a misconfigured deployment is noticed.
			throw new IllegalStateException(
					"home-service.payments.secrets.generate-missing is for local development and tests only");
		}
		List<Key> keys = new ArrayList<>();
		if (isBlank(properties.tokenKey())) {
			if (!generate) {
				throw new IllegalStateException("Missing secret home-service.payments.secrets.token-key "
						+ "(PAYMENT_TOKEN_KEY): supply it from the secrets manager");
			}
			byte[] key = new byte[MIN_KEY_BYTES];
			new SecureRandom().nextBytes(key);
			keys.add(new Key("generated-" + UUID.randomUUID().toString().substring(0, 8), key));
			log.warn("No payment token key configured: generated a throwaway one. Payment links will not survive a "
					+ "restart.");
		}
		else {
			keys.add(key(properties.tokenKeyId(), properties.tokenKey()));
		}
		if (!isBlank(properties.previousTokenKey())) {
			Key previous = key(properties.previousTokenKeyId(), properties.previousTokenKey());
			if (previous.id().equals(keys.getFirst().id())) {
				throw new IllegalStateException("The previous payment token key needs its own key ID");
			}
			keys.add(previous);
		}
		List<byte[]> websiteKeyHashes = new ArrayList<>();
		for (String hash : new String[] { properties.websiteServiceKeyHash(), properties.previousWebsiteServiceKeyHash() }) {
			if (isBlank(hash)) {
				continue;
			}
			if (!SHA256_HEX.matcher(hash.strip()).matches()) {
				throw new IllegalStateException(
						"home-service.payments.secrets.website-service-key-hash is a SHA-256 hash in lower-case hex");
			}
			websiteKeyHashes.add(HexFormat.of().parseHex(hash.strip()));
		}
		if (production && websiteKeyHashes.isEmpty()) {
			throw new IllegalStateException("Missing secret home-service.payments.secrets.website-service-key-hashes "
					+ "(PAYMENT_WEBSITE_SERVICE_KEY_HASH): supply it from the secrets manager");
		}
		if (production && payments.links().websiteBaseUrl() == null) {
			throw new IllegalStateException(
					"Missing home-service.payments.links.website-base-url (PAYMENT_LINK_WEBSITE_BASE_URL)");
		}
		if (production && !"https".equals(payments.links().websiteBaseUrl().getScheme())) {
			// A link carries a bearer token: never over plain HTTP outside local development and tests.
			throw new IllegalStateException("home-service.payments.links.website-base-url must be an https URL");
		}
		return new PaymentSecrets(keys, websiteKeyHashes);
	}

	/** The ID of the key new values are computed with. */
	public String currentKeyId() {
		return this.keys.getFirst().id();
	}

	/** The configured key IDs, the current one first. */
	public List<String> keyIds() {
		return this.keys.stream().map(Key::id).toList();
	}

	/** HMAC-SHA256 of {@code value} under the current key's key for {@code purpose}. */
	public byte[] hmac(Purpose purpose, String value) {
		return hmac(this.keys.getFirst(), purpose, value);
	}

	/** HMAC-SHA256 of {@code value} under the named key's key for {@code purpose}, if it is configured. */
	public Optional<byte[]> hmac(String keyId, Purpose purpose, String value) {
		return this.keys.stream().filter(key -> key.id().equals(keyId)).findFirst().map(key -> hmac(key, purpose, value));
	}

	/**
	 * Whether {@code presented} is a valid website-server key: its SHA-256 equals one of the configured
	 * hashes, compared in constant time.
	 */
	public boolean isWebsiteServiceKey(@Nullable String presented) {
		if (presented == null || presented.isEmpty() || presented.length() > 512) {
			return false;
		}
		byte[] hash = sha256(presented);
		boolean valid = false;
		for (byte[] configured : this.websiteKeyHashes) {
			// Every hash is compared, so the time taken says nothing about which one matched.
			valid |= MessageDigest.isEqual(configured, hash);
		}
		return valid;
	}

	@Override
	public String toString() {
		return "PaymentSecrets[keyIds=" + keyIds() + ", websiteServiceKeys=" + this.websiteKeyHashes.size() + "]";
	}

	private static byte[] hmac(Key key, Purpose purpose, String value) {
		SecretKey derived = new SecretKeySpec(mac(key.secret(), purpose.label), "HmacSHA256");
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(derived);
			return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available", ex);
		}
	}

	private static byte[] mac(byte[] key, String data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal(("home-service/billing/" + data).getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA256 is not available", ex);
		}
	}

	private static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static boolean isBlank(@Nullable String value) {
		return value == null || value.isBlank();
	}

	private static Key key(@Nullable String id, @Nullable String base64) {
		if (id == null || !KEY_ID.matcher(id).matches()) {
			throw new IllegalStateException("A payment token key ID is 1 to 40 letters, digits and hyphens");
		}
		byte[] secret;
		try {
			secret = Base64.getDecoder().decode(Objects.requireNonNullElse(base64, "").strip());
		}
		catch (IllegalArgumentException ex) {
			// The message must not echo any part of the key.
			throw new IllegalStateException("Payment token key " + id + " is not valid Base64");
		}
		if (secret.length < MIN_KEY_BYTES) {
			throw new IllegalStateException("Payment token key " + id + " must be at least " + MIN_KEY_BYTES + " bytes");
		}
		return new Key(id, secret);
	}

	private record Key(String id, byte[] secret) {

		@Override
		public String toString() {
			return "Key[" + id + "]";
		}

	}

}
