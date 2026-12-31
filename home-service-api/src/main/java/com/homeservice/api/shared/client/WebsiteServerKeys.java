package com.homeservice.api.shared.client;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * The check of the website server's {@code X-Service-Key} (contract shared.yaml,
 * {@code websiteServer}): the key is configured only as its SHA-256, and a presented key is valid
 * when its SHA-256 equals one of the configured hashes, compared in constant time. Two hashes may
 * be configured at once, so the key can be rotated.
 * <p>
 * <b>Fail closed.</b> In staging and production the API refuses to start without a hash. In local
 * development and tests a missing hash means no key is valid, so every {@code X-Client-IP} is
 * ignored. {@link #toString} names only how many hashes are configured.
 */
public final class WebsiteServerKeys {

	/** The longest key checked; anything longer is refused without hashing it. */
	static final int MAX_KEY_LENGTH = 512;

	private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

	private final List<byte[]> hashes;

	private WebsiteServerKeys(List<byte[]> hashes) {
		this.hashes = List.copyOf(hashes);
	}

	/**
	 * Reads the configured hashes.
	 * @param production whether the staging or prod profile is active, or neither local nor test is:
	 * then a hash is required
	 * @throws IllegalStateException if a hash is malformed, or missing in production
	 */
	static WebsiteServerKeys load(WebsiteServerProperties properties, boolean production) {
		List<byte[]> hashes = new ArrayList<>();
		addHash(hashes, properties.serviceKeyHash());
		addHash(hashes, properties.previousServiceKeyHash());
		if (production && hashes.isEmpty()) {
			throw new IllegalStateException("Missing secret home-service.website-server.service-key-hash "
					+ "(PAYMENT_WEBSITE_SERVICE_KEY_HASH): supply it from the secrets manager");
		}
		return new WebsiteServerKeys(hashes);
	}

	private static void addHash(List<byte[]> hashes, @Nullable String hash) {
		if (hash == null || hash.isBlank()) {
			return;
		}
		if (!SHA256_HEX.matcher(hash.strip()).matches()) {
			throw new IllegalStateException(
					"home-service.website-server.service-key-hash is a SHA-256 hash in lower-case hex");
		}
		hashes.add(HexFormat.of().parseHex(hash.strip()));
	}

	/**
	 * Whether {@code presented} is a valid website-server key: its SHA-256 equals one of the configured
	 * hashes, compared in constant time.
	 */
	public boolean isValid(@Nullable String presented) {
		if (presented == null || presented.isEmpty() || presented.length() > MAX_KEY_LENGTH) {
			return false;
		}
		byte[] hash = sha256(presented);
		boolean valid = false;
		for (byte[] configured : this.hashes) {
			// Every hash is compared, so the time taken says nothing about which one matched.
			valid |= MessageDigest.isEqual(configured, hash);
		}
		return valid;
	}

	@Override
	public String toString() {
		return "WebsiteServerKeys[hashes=" + this.hashes.size() + "]";
	}

	private static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

}
