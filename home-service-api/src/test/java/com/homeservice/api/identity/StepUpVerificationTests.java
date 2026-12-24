package com.homeservice.api.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import com.homeservice.api.identity.security.AuthenticatedUserToken;

/** A sensitive action passes only within the allowed age of the user's last verification. */
class StepUpVerificationTests {

	static final Instant NOW = Instant.parse("2026-12-24T15:00:00Z");

	private final StepUpVerification stepUp = new StepUpVerification(
			IdentityTestProperties.withStepUpMaxAge(Duration.ofMinutes(5)), Clock.fixed(NOW, ZoneOffset.UTC));

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void aRecentVerificationIsEnough() {
		signInAt(NOW.minus(Duration.ofMinutes(5)).plusMillis(1));

		assertThatNoException().isThrownBy(stepUp::require);
	}

	@Test
	void anOlderVerificationNeedsAStepUp() {
		signInAt(NOW.minus(Duration.ofMinutes(5)));

		StepUpRequiredException required = catchThrowableOfType(StepUpRequiredException.class, stepUp::require);

		assertThat(required.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(required.getBody().getType()).hasToString(StepUpRequiredException.TYPE);
		assertThat(required.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
			.contains("insufficient_user_authentication");
	}

	@Test
	void noOneSignedInIsAnAuthenticationError() {
		assertThatExceptionOfType(AuthenticationRequiredException.class).isThrownBy(stepUp::require);
	}

	private static void signInAt(Instant authenticatedAt) {
		SecurityContextHolder.getContext().setAuthentication(new AuthenticatedUserToken(new AuthenticatedUser(
				PrincipalType.CUSTOMER, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), authenticatedAt,
				List.of("otp"))));
	}

}
