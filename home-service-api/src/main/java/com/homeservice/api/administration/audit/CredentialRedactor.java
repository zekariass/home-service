package com.homeservice.api.administration.audit;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditDetailsRedactor;
import com.homeservice.api.administration.AuditRecord;

/**
 * The built-in {@link AuditDetailsRedactor}: masks the value of every key that names a credential,
 * at any depth, so a password, token or one-time code passed by mistake is never stored. A key
 * matches when, lower-cased and with everything but letters and digits removed, it ends with one
 * of {@link #CREDENTIAL_SUFFIXES} (so {@code refreshToken}, {@code api_key} and {@code otp} all
 * match).
 * <p>
 * It runs last, after every module's own redactors.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class CredentialRedactor implements AuditDetailsRedactor {

	static final List<String> CREDENTIAL_SUFFIXES = List.of("password", "passcode", "secret", "token", "otp", "pin",
			"cvv", "apikey", "privatekey", "credential", "credentials");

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
		return CREDENTIAL_SUFFIXES.stream().anyMatch(normalised::endsWith);
	}

}
