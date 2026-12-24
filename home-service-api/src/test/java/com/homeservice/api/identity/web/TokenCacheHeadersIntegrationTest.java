package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.time.TestClock;

/**
 * Every answer that issues a token (sign-in, refresh, step-up) tells caches never to store it:
 * {@code Cache-Control: no-store} and {@code Pragma: no-cache} (RFC 6749 §5.1), and the contract
 * documents both headers on each of them.
 */
@IntegrationTest
class TokenCacheHeadersIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T14:00:00Z");

	static final String SIGN_IN = "/api/v1/auth/otp/verifications";

	static final String REFRESH = "/api/v1/auth/tokens/refresh";

	static final String STEP_UP = "/api/v1/auth/step-up/verifications";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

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
	void everyTokenAnswerIsNeverStored() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE);
		assertNeverStored(signedIn, SIGN_IN);

		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);
		assertNeverStored(refreshed, REFRESH);

		String token = refreshed.string("accessToken");
		clock.advance(Duration.ofMinutes(1));
		Answer stepUpChallenge = api.post("/api/v1/auth/step-up/challenges", null, null, token);
		Answer steppedUp = api.post(STEP_UP,
				Map.of("challengeId", stepUpChallenge.string("challengeId"), "code", code(stepUpChallenge)), null, token);
		assertNeverStored(steppedUp, STEP_UP);
	}

	@Test
	void theContractDocumentsBothHeadersOnEveryTokenAnswer() {
		OpenApiContract contract = OpenApiContract.load();
		for (String path : new String[] { SIGN_IN, REFRESH, STEP_UP }) {
			assertThat(contract.response("POST", path, 200).headers()).as(path)
				.contains(HttpHeaders.CACHE_CONTROL, HttpHeaders.PRAGMA);
		}
	}

	private static void assertNeverStored(Answer answer, String path) {
		assertThat(answer.status()).as(path).isEqualTo(200);
		assertThat(answer.json()).as(path).containsKey("accessToken");
		assertThat(answer.headers().get(HttpHeaders.CACHE_CONTROL)).as("Cache-Control of %s", path)
			.containsExactly("no-store");
		assertThat(answer.headers().get(HttpHeaders.PRAGMA)).as("Pragma of %s", path).containsExactly("no-cache");
	}

	private String code(Answer challenge) {
		return data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
	}

}
