package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.AuthenticationRequiredException;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.identity.StepUpRequiredException;
import com.homeservice.api.identity.StepUpVerification;
import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.security.AuthenticatedUserToken;
import com.homeservice.api.shared.time.TestClock;

/** Step-up re-verification over HTTP, and the guard sensitive actions call. */
@IntegrationTest
class StepUpIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T12:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	IdentityProperties properties;

	@Autowired
	StepUpVerification stepUp;

	IdentityApi api;

	IdentityTestData data;

	@BeforeEach
	void setUp() {
		api = new IdentityApi(port);
		data = IdentityTestData.from(context);
		data.reset();
		clock.fixAt(T0);
	}

	@AfterEach
	void tearDown() {
		clock.useSystemTime();
		data.reset();
	}

	@Test
	void aStaleSignInNeedsAStepUpCodeAfterWhichTheSensitiveActionIsAllowed() {
		Answer signedIn = signIn();
		assertThat(stepUpPasses(signedIn.string("accessToken"))).as("right after sign-in").isTrue();

		clock.advance(properties.stepUp().maxAge());
		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);
		String stale = refreshed.string("accessToken");
		assertThat(api.me(stale).json()).as("a refresh keeps the verification time")
			.containsEntry("authenticatedAt", T0.toString());
		assertThat(stepUpPasses(stale)).isFalse();

		Answer challenge = api.post("/api/v1/auth/step-up/challenges", null, null, stale);
		assertThat(challenge.status()).isEqualTo(202);
		Answer verified = api.post("/api/v1/auth/step-up/verifications",
				Map.of("challengeId", challenge.string("challengeId"), "code", code(challenge)), null, stale);

		assertThat(verified.status()).isEqualTo(200);
		assertThat(verified.json()).containsEntry("tokenType", "Bearer").containsKeys("accessToken", "expiresIn");
		String fresh = verified.string("accessToken");
		assertThat(api.me(fresh).json()).containsEntry("authenticatedAt", clock.instant().toString());
		assertThat(stepUpPasses(fresh)).isTrue();
		assertThat(api.refresh(refreshed.string("refreshToken"), IdentityApi.DEVICE).status())
			.as("the session goes on").isEqualTo(200);
	}

	@Test
	void aWrongStepUpCodeIsRefusedAndCounted() {
		String token = signIn().string("accessToken");
		clock.advance(properties.otp().resendInterval());
		Answer challenge = api.post("/api/v1/auth/step-up/challenges", null, null, token);

		Answer wrong = api.post("/api/v1/auth/step-up/verifications",
				Map.of("challengeId", challenge.string("challengeId"), "code", OtpSignInIntegrationTest.wrongCode(code(challenge))),
				null, token);

		assertThat(wrong.status()).isEqualTo(401);
		assertThat(data.jdbc().queryForObject("select failed_attempts from otp_challenges where id = ?", Integer.class,
				UUID.fromString(challenge.string("challengeId")))).isEqualTo(1);
	}

	@Test
	void aSignInCodeCannotBeUsedForStepUp() {
		String token = signIn().string("accessToken");
		clock.advance(properties.otp().resendInterval());
		Answer signInChallenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");

		Answer answer = api.post("/api/v1/auth/step-up/verifications",
				Map.of("challengeId", signInChallenge.string("challengeId"), "code", code(signInChallenge)), null, token);

		assertThat(answer.status()).isEqualTo(401);
	}

	@Test
	void stepUpCountsTheWebsiteServersVisitorsApart() {
		String token = signIn().string("accessToken");
		Map<String, String> first = IdentityApi.website(IdentityApi.WEBSITE_KEY, "192.0.2.20");
		Map<String, String> second = IdentityApi.website(IdentityApi.WEBSITE_KEY, "192.0.2.21");
		IdentityProperties.Otp otp = properties.otp();
		clock.advance(otp.resendInterval());
		// The first visitor uses up its budgets on sign-in, which step-up shares.
		for (int i = 0; i < otp.maxSendsPerClient(); i++) {
			assertThat(api.exchange(HttpMethod.POST, "/api/v1/auth/otp/challenges",
					Map.of("phoneNumber", String.format("+2519%08d", 5000 + i), "accountType", "CUSTOMER"), "ET", null,
					first).status()).isEqualTo(202);
		}
		for (int i = 0; i < otp.maxVerificationsPerClient(); i++) {
			assertThat(api.exchange(HttpMethod.POST, "/api/v1/auth/otp/verifications", Map.of("challengeId",
					UUID.randomUUID(), "code", "000000", "deviceId", IdentityApi.DEVICE), "ET", null, first).status())
				.isEqualTo(401);
		}

		assertThat(api.exchange(HttpMethod.POST, "/api/v1/auth/step-up/challenges", null, null, token, first).status())
			.isEqualTo(429);
		assertThat(api.exchange(HttpMethod.POST, "/api/v1/auth/step-up/verifications",
				Map.of("challengeId", UUID.randomUUID(), "code", "000000"), null, token, first).status())
			.isEqualTo(429);
		Answer challenge = api.exchange(HttpMethod.POST, "/api/v1/auth/step-up/challenges", null, null, token, second);
		assertThat(challenge.status()).isEqualTo(202);
		assertThat(api.exchange(HttpMethod.POST, "/api/v1/auth/step-up/verifications",
				Map.of("challengeId", challenge.string("challengeId"), "code", code(challenge)), null, token, second)
			.status()).isEqualTo(200);
	}

	@Test
	void stepUpNeedsASignedInUser() {
		assertThat(api.post("/api/v1/auth/step-up/challenges", null, "ET", null).status()).isEqualTo(401);
	}

	/** Runs the guard as the token's principal, as a sensitive action would. */
	private boolean stepUpPasses(String token) {
		Map<String, Object> me = api.me(token).json();
		AuthenticatedUser user = new AuthenticatedUser(PrincipalType.CUSTOMER, UUID.fromString((String) me.get("id")),
				UUID.fromString((String) me.get("marketId")), UUID.fromString((String) me.get("sessionId")),
				Instant.parse((String) me.get("authenticatedAt")), List.of("otp"));
		SecurityContextHolder.getContext().setAuthentication(new AuthenticatedUserToken(user));
		try {
			stepUp.require();
			return true;
		}
		catch (StepUpRequiredException ex) {
			return false;
		}
		finally {
			SecurityContextHolder.clearContext();
		}
	}

	private Answer signIn() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE);
		assertThat(signedIn.status()).isEqualTo(200);
		return signedIn;
	}

	private String code(Answer challenge) {
		return data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
	}

	@Test
	void theGuardNeedsASignedInUser() {
		assertThatThrownBy(stepUp::require).isInstanceOf(AuthenticationRequiredException.class);
	}

}
