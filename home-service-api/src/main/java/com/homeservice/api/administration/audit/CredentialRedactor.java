package com.homeservice.api.administration.audit;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditDetailsRedactor;
import com.homeservice.api.administration.AuditRecord;

/**
 * The built-in {@link AuditDetailsRedactor}: masks the value of every key that names a credential,
 * at any depth, so a password, token or one-time code passed by mistake is never stored.
 * <p>
 * A key matches when, lower-cased and with everything but letters and digits removed, it
 * <b>contains</b> one of {@link #CONTAINED_TERMS} (so {@code passwordHash}, {@code refreshToken},
 * {@code api_key} and {@code Authorization} match), or when one of its <b>words</b> (split at
 * camel case, underscores, hyphens, dots and spaces) is one of {@link #WORD_TERMS} (so
 * {@code otpCode}, {@code pin_code} and {@code card-cvv} match, but {@code shippingMethod} and
 * {@code footprint} do not). Short terms are matched as words only because, as substrings, they
 * appear inside ordinary words.
 * <p>
 * It runs last, after every module's own redactors.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class CredentialRedactor implements AuditDetailsRedactor {

	static final List<String> CONTAINED_TERMS = List.of("password", "passwd", "passcode", "secret", "token",
			"authorization", "cookie", "apikey", "privatekey", "credential", "signature");

	static final List<String> WORD_TERMS = List.of("otp", "pin", "cvv", "cvc");

	private static final Pattern WORD_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+");

	@Override
	public Map<String, @Nullable Object> redact(AuditRecord record, Map<String, @Nullable Object> details) {
		redactMap(details);
		return details;
	}

	private static void redactMap(Map<String, @Nullable Object> map) {
		for (Map.Entry<String, @Nullable Object> entry : map.entrySet()) {
			if (isCredential(entry.getKey())) {
				entry.setValue(REDACTED);
			}
			else {
				redactValue(entry.getValue());
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static void redactValue(@Nullable Object value) {
		if (value instanceof Map<?, ?> map) {
			redactMap((Map<String, @Nullable Object>) map);
		}
		else if (value instanceof List<?> list) {
			list.forEach(CredentialRedactor::redactValue);
		}
	}

	static boolean isCredential(String key) {
		String normalised = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
		if (CONTAINED_TERMS.stream().anyMatch(normalised::contains)) {
			return true;
		}
		return Arrays.stream(WORD_BOUNDARY.split(key))
			.map(word -> word.toLowerCase(Locale.ROOT))
			.anyMatch(WORD_TERMS::contains);
	}

}
