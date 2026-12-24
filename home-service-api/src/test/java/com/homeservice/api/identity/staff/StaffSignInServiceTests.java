package com.homeservice.api.identity.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.identity.IdentityTestProperties;
import com.homeservice.api.identity.config.IdentitySecrets;
import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.identity.session.AccessTokenIssuer;

/**
 * Staff sign-in stays closed until D5 picks the identity provider, and even then issues a token
 * only after MFA, and only to a known, active staff user.
 */
class StaffSignInServiceTests {

	static final Instant NOW = Instant.parse("2026-12-24T14:00:00Z");

	static final String IDP = "https://idp.example.test";

	static final StaffCredential CREDENTIAL = new StaffCredential("fake-assertion");

	private final IdentitySecrets secrets = IdentitySecrets.load(null, null, null, true);

	private final AccessTokenIssuer issuer = new AccessTokenIssuer(secrets, IdentityTestProperties.defaults(),
			Clock.fixed(NOW, ZoneOffset.UTC));

	private final StaffUserRepository staffUsers = mock(StaffUserRepository.class);

	@Test
	void staffSignInIsUnavailableUntilAnIdentityProviderIsChosen() {
		StaffSignInService service = new StaffSignInService(new DisabledStaffIdentityVerifier(), staffUsers, issuer);

		assertThatExceptionOfType(StaffSignInUnavailableException.class).isThrownBy(() -> service.signIn(CREDENTIAL));
		assertThat(StaffSignInUnavailableException.class.getAnnotation(ResponseStatus.class).code())
			.isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
	}

	@Test
	void signInWithoutMfaIsRejected() {
		StaffUserEntity user = known("staff-1");
		StaffSignInService service = service(List.of("pwd"));

		assertThatExceptionOfType(StaffSignInRejectedException.class).isThrownBy(() -> service.signIn(CREDENTIAL));
		assertThat(user.isActive()).isTrue();
	}

	@Test
	void unknownOrDisabledStaffUsersAreRejected() {
		StaffSignInService service = service(List.of("pwd", "mfa"));
		when(staffUsers.findByIdentityProviderAndExternalSubject(IDP, "staff-1")).thenReturn(Optional.empty());

		assertThatExceptionOfType(StaffSignInRejectedException.class).isThrownBy(() -> service.signIn(CREDENTIAL));

		known("staff-1").disable();
		assertThatExceptionOfType(StaffSignInRejectedException.class).isThrownBy(() -> service.signIn(CREDENTIAL));
	}

	@Test
	void anActiveStaffUserWithMfaGetsAStaffToken() {
		StaffUserEntity user = known("staff-1");

		String token = service(List.of("pwd", "mfa")).signIn(CREDENTIAL).value();

		NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(secrets.publicKey()).validateType(false).build();
		decoder.setJwtValidator(jwt -> OAuth2TokenValidatorResult.success());
		Jwt jwt = decoder.decode(token);
		assertThat(jwt.getSubject()).isEqualTo(String.valueOf(user.getId()));
		assertThat(jwt.getAudience()).containsExactly("home-service-admin");
		assertThat(jwt.getClaimAsString("principal_type")).isEqualTo("STAFF");
		assertThat(jwt.getClaimAsStringList("amr")).containsExactly("pwd", "mfa");
		assertThat(jwt.getClaims()).doesNotContainKeys("market_id", "sid");
		assertThat(jwt.getExpiresAt()).isEqualTo(NOW.plusSeconds(15 * 60));
		assertThat(jwt.getHeaders()).containsEntry("kid", secrets.keyId()).containsEntry("typ", "at+jwt");
	}

	private StaffSignInService service(List<String> methods) {
		StaffIdentityVerifier verifier = credential -> new VerifiedStaffIdentity(IDP, "staff-1", NOW.minusSeconds(5), methods);
		return new StaffSignInService(verifier, staffUsers, issuer);
	}

	private StaffUserEntity known(String subject) {
		StaffUserEntity user = new StaffUserEntity(IDP, subject);
		ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
		when(staffUsers.findByIdentityProviderAndExternalSubject(IDP, subject)).thenReturn(Optional.of(user));
		return user;
	}

}
