package com.homeservice.api.administration.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.homeservice.api.administration.AuditDetailsRedactor;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.shared.statemachine.Actor;

class CredentialRedactorTests {

	private final CredentialRedactor redactor = new CredentialRedactor();

	private final AuditRecord record = new AuditRecord(Actor.staff("staff-1"), "staff.password-reset",
			"identity.staff-user", "staff-1", null, Map.of());

	@Test
	void credentialKeysAreMaskedAtAnyDepth() {
		Map<String, @Nullable Object> nested = new LinkedHashMap<>(Map.of("api_key", "k", "label", "keep"));
		List<@Nullable Object> list = new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("otp", "123456"))));
		Map<String, @Nullable Object> details = new LinkedHashMap<>();
		details.put("password", "p");
		details.put("refreshToken", "t");
		details.put("client-secret", "s");
		details.put("reason", "customer request");
		details.put("gateway", nested);
		details.put("codes", list);

		Map<String, @Nullable Object> redacted = this.redactor.redact(this.record, details);

		assertThat(redacted).containsEntry("password", AuditDetailsRedactor.REDACTED)
			.containsEntry("refreshToken", AuditDetailsRedactor.REDACTED)
			.containsEntry("client-secret", AuditDetailsRedactor.REDACTED)
			.containsEntry("reason", "customer request");
		assertThat(nested).containsEntry("api_key", AuditDetailsRedactor.REDACTED).containsEntry("label", "keep");
		assertThat(list.getFirst()).isEqualTo(Map.of("otp", AuditDetailsRedactor.REDACTED));
	}

	@ParameterizedTest
	@ValueSource(strings = { "password", "passwordHash", "newPassword", "client-secret", "refreshToken",
			"tokenCount", "Authorization", "set_cookie", "api_key", "X-Api-Key", "privateKey", "credentials",
			"otp", "otpCode", "OTP", "pin", "PIN", "pinCode", "card_pin", "card-cvv", "webhookSignature" })
	void credentialKeysMatch(String key) {
		assertThat(CredentialRedactor.isCredential(key)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "amount", "reason", "shippingAddressId", "shipping_method", "footprint", "opinion",
			"spinner", "currency", "refundId", "label" })
	void ordinaryKeysAreKept(String key) {
		assertThat(CredentialRedactor.isCredential(key)).isFalse();
	}

}
