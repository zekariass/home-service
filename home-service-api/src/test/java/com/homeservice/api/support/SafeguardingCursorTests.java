package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class SafeguardingCursorTests {

	@Test
	void anIssuedCursorDecodesToItsOffset() {
		assertThat(SafeguardingCursor.decode(SafeguardingCursor.encode(50))).isEqualTo(50);
		assertThat(SafeguardingCursor.decode(null)).isZero();
	}

	@Test
	void aForgedCursorBeyondTheCapIsABadRequestNotAnOverflow() {
		assertThatExceptionOfType(SafeguardingBadRequestException.class)
			.isThrownBy(() -> SafeguardingCursor.decode(forged("o:" + Integer.MAX_VALUE)));
		assertThatExceptionOfType(SafeguardingBadRequestException.class)
			.isThrownBy(() -> SafeguardingCursor.decode(forged("o:" + (SafeguardingCursor.MAX_OFFSET + 1))));
		assertThatExceptionOfType(SafeguardingBadRequestException.class)
			.isThrownBy(() -> SafeguardingCursor.decode(forged("x:1")));
	}

	private static String forged(String text) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

}
