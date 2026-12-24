package com.homeservice.api.administration.versioning;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Which configuration version a record used, in the current market: the type, the key and the
 * version number, for example {@code pricing.rule-set / cleaning.deep / 3}. A request, offer,
 * agreement or earning stores it (or the version's ID) when it is created, and reads the same
 * version back with {@link ConfigVersions#get(ConfigType, ConfigVersionRef)} for as long as it
 * exists, whatever has been published since.
 *
 * @param type the {@link ConfigType#name() type name}
 * @param key the configured thing, chosen by the owning module (see {@link #checkKey})
 * @param number the version number, from 1
 */
public record ConfigVersionRef(String type, String key, int number) {

	private static final Pattern KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,199}");

	public ConfigVersionRef {
		Objects.requireNonNull(type, "type");
		checkKey(key);
		if (number < 1) {
			throw new IllegalArgumentException("Config version number must be at least 1: " + number);
		}
	}

	/**
	 * Checks a configuration key: 1 to 200 letters, digits, dots, hyphens, underscores or colons,
	 * starting with a letter or digit, for example {@code cleaning.deep} or a UUID. Keys must not
	 * contain personal data.
	 * @return the key
	 */
	public static String checkKey(String key) {
		Objects.requireNonNull(key, "key");
		if (!KEY.matcher(key).matches()) {
			throw new IllegalArgumentException(
					"Config key must be 1 to 200 letters, digits, '.', '-', '_' or ':', for example 'cleaning.deep': "
							+ key);
		}
		return key;
	}

	@Override
	public String toString() {
		return this.type + "/" + this.key + "/" + this.number;
	}

}
