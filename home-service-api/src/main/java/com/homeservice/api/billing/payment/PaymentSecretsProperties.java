package com.homeservice.api.billing.payment;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The payment secrets as configured, {@code home-service.payments.secrets.*}: from the secrets
 * manager in staging and production (environment variables), never committed. Read only by
 * {@link PaymentSecrets}; never logged ({@link #toString} names the key IDs only).
 *
 * @param tokenKeyId the ID of the current server key, recorded on every value computed with it
 * @param tokenKey the current server key for payment-link tokens, idempotency fingerprints and
 * other keyed pseudonyms: at least 32 random bytes, Base64
 * @param previousTokenKeyId during a rotation, the ID of the previous key
 * @param previousTokenKey during a rotation, the previous key: values computed with it are still
 * found
 * @param generateMissing whether a missing token key may be generated at start-up (local
 * development and tests only; refused with the staging or prod profile)
 */
@ConfigurationProperties("home-service.payments.secrets")
public record PaymentSecretsProperties(@Nullable String tokenKeyId, @Nullable String tokenKey,
		@Nullable String previousTokenKeyId, @Nullable String previousTokenKey, boolean generateMissing) {

	@Override
	public String toString() {
		return "PaymentSecretsProperties[tokenKeyId=" + tokenKeyId + ", previousTokenKeyId=" + previousTokenKeyId
				+ ", generateMissing=" + generateMissing + "]";
	}

}
