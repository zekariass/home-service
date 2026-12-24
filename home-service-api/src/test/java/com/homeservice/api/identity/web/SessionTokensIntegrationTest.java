package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.shared.time.TestClock;

/**
 * Access tokens, rotating refresh tokens and sessions over HTTP (acceptance criterion: a refresh
 * token used twice revokes the session), and the market a signed-in customer acts in.
 */
@IntegrationTest
class SessionTokensIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T10:00:00Z");

	/** Rounds of each race test, so a lost lock order shows up on every run, not by luck. */
	static final int ROUNDS = 20;

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	IdentityProperties properties;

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
	void aRefreshRotatesTheRefreshTokenAndKeepsTheSession() {
		Answer signedIn = signIn(IdentityApi.DEVICE);

		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);

		assertThat(refreshed.status()).isEqualTo(200);
		assertThat(refreshed.string("refreshToken")).isNotEqualTo(signedIn.string("refreshToken"));
		assertThat(refreshed.string("sessionId")).isEqualTo(signedIn.string("sessionId"));
		assertThat(api.me(refreshed.string("accessToken")).status()).isEqualTo(200);
		assertThat(api.refresh(refreshed.string("refreshToken"), IdentityApi.DEVICE).status()).isEqualTo(200);
	}

	@Test
	void aRefreshTokenUsedTwiceRevokesTheSession() {
		Answer signedIn = signIn(IdentityApi.DEVICE);
		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);
		assertThat(refreshed.status()).isEqualTo(200);

		Answer replay = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);

		assertThat(replay.status()).isEqualTo(401);
		assertThat(replay.json()).containsEntry("detail", "The refresh token is not valid.");
		assertThat(api.refresh(refreshed.string("refreshToken"), IdentityApi.DEVICE).status())
			.as("the newest refresh token of the revoked session").isEqualTo(401);
		assertThat(api.me(refreshed.string("accessToken")).status()).as("its access token").isEqualTo(401);
		assertThat(api.me(signedIn.string("accessToken")).status()).isEqualTo(401);
		assertThat(sessionState(signedIn)).isEqualTo("REVOKED/REFRESH_TOKEN_REUSED");
	}

	@Test
	void reuseRevokesOnlyThatSessionNotTheAccountsOtherDevices() {
		Answer phone = signIn("test-device-phone");
		clock.advance(properties.otp().resendInterval());
		Answer tablet = signIn("test-device-tablet");
		api.refresh(phone.string("refreshToken"), "test-device-phone");

		api.refresh(phone.string("refreshToken"), "test-device-phone");

		assertThat(api.me(phone.string("accessToken")).status()).isEqualTo(401);
		assertThat(api.me(tablet.string("accessToken")).status()).isEqualTo(200);
		assertThat(api.refresh(tablet.string("refreshToken"), "test-device-tablet").status()).isEqualTo(200);
	}

	@Test
	void aRefreshTokenPresentedFromAnotherDeviceRevokesTheSession() {
		Answer signedIn = signIn(IdentityApi.DEVICE);

		assertThat(api.refresh(signedIn.string("refreshToken"), "test-device-other").status()).isEqualTo(401);

		assertThat(api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE).status()).isEqualTo(401);
		assertThat(api.me(signedIn.string("accessToken")).status()).isEqualTo(401);
		assertThat(sessionState(signedIn)).isEqualTo("REVOKED/DEVICE_MISMATCH");
	}

	@Test
	void anUnknownRefreshTokenIsRefusedAndAnExpiredOneToo() {
		assertThat(api.refresh("hsrt_not-a-real-token", IdentityApi.DEVICE).status()).isEqualTo(401);

		Answer signedIn = signIn(IdentityApi.DEVICE);
		clock.advance(properties.tokens().refreshTokenLifetime());
		assertThat(api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE).status()).isEqualTo(401);
	}

	@Test
	void signingOutEndsTheSessionsTokens() {
		Answer signedIn = signIn(IdentityApi.DEVICE);

		Answer signOut = api.delete("/api/v1/auth/sessions/current", null, signedIn.string("accessToken"));

		assertThat(signOut.status()).isEqualTo(204);
		assertThat(api.me(signedIn.string("accessToken")).status()).isEqualTo(401);
		assertThat(api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE).status()).isEqualTo(401);
		assertThat(sessionState(signedIn)).isEqualTo("REVOKED/SIGNED_OUT");
	}

	@Test
	void anAccessTokenExpiresAfterItsLifetime() {
		Answer signedIn = signIn(IdentityApi.DEVICE);
		clock.advance(properties.tokens().accessTokenLifetime().minusSeconds(1));
		assertThat(api.me(signedIn.string("accessToken")).status()).isEqualTo(200);

		clock.advance(Duration.ofSeconds(1));

		Answer expired = api.me(signedIn.string("accessToken"));
		assertThat(expired.status()).isEqualTo(401);
		assertThat(expired.headers().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(expired.headers().getFirst("WWW-Authenticate")).startsWith("Bearer");
	}

	@Test
	void aTamperedOrMissingTokenIsA401Problem() {
		Answer signedIn = signIn(IdentityApi.DEVICE);
		String token = signedIn.string("accessToken");
		String tampered = token.substring(0, token.length() - 4) + (token.endsWith("AAAA") ? "BBBB" : "AAAA");

		assertThat(api.me(tampered).status()).isEqualTo(401);
		Answer missing = api.get("/api/v1/auth/me", null, null);
		assertThat(missing.status()).isEqualTo(401);
		assertThat(missing.json()).containsEntry("detail", "Authentication is required.");
	}

	@Test
	void aCustomerActsInTheirAccountsMarketAndCannotNameAnother() {
		Answer signedIn = signIn(IdentityApi.DEVICE);
		String token = signedIn.string("accessToken");

		assertThat(api.get("/api/v1/auth/me", null, token).json()).containsEntry("marketId", data.market("ET").toString());
		assertThat(api.get("/api/v1/auth/me", "ET", token).status()).isEqualTo(200);
		Answer otherMarket = api.get("/api/v1/auth/me", "UG", token);
		assertThat(otherMarket.status()).isEqualTo(403);
		assertThat(otherMarket.json()).containsEntry("detail", "The signed-in user cannot act in this market.");
	}

	@Test
	void customersCannotUseStaffOperations() {
		String token = signIn(IdentityApi.DEVICE).string("accessToken");

		assertThat(api.get("/api/v1/approvals", null, token).status()).isEqualTo(403);
		assertThat(api.post("/api/v1/approvals/" + UUID.randomUUID() + "/decision",
				Map.of("decision", "APPROVE"), null, token).status()).isEqualTo(403);
	}

	@Test
	void signingInAgainOnTheSameDeviceReplacesThePreviousSession() {
		Answer first = signIn(IdentityApi.DEVICE);
		clock.advance(properties.otp().resendInterval());

		signIn(IdentityApi.DEVICE);

		assertThat(api.me(first.string("accessToken")).status()).isEqualTo(401);
		assertThat(sessionState(first)).isEqualTo("REVOKED/REPLACED");
	}

	@Test
	void twoConcurrentRefreshesWithOneTokenGiveOneSuccessAndRevokeTheSession() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			nextRound();
			Answer signedIn = signIn(IdentityApi.DEVICE);
			String refreshToken = signedIn.string("refreshToken");

			List<Answer> answers = concurrently(() -> api.refresh(refreshToken, IdentityApi.DEVICE),
					() -> api.refresh(refreshToken, IdentityApi.DEVICE));

			assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(200, 401);
			assertThat(sessionState(signedIn)).isEqualTo("REVOKED/REFRESH_TOKEN_REUSED");
			Answer winner = answers.stream().filter(answer -> answer.status() == 200).findFirst().orElseThrow();
			assertThat(api.refresh(winner.string("refreshToken"), IdentityApi.DEVICE).status()).isEqualTo(401);
			assertThat(api.me(winner.string("accessToken")).status()).isEqualTo(401);
		}
	}

	@Test
	void aRefreshRacingASignOutNeitherDeadlocksNorFails() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			nextRound();
			Answer signedIn = signIn(IdentityApi.DEVICE);

			List<Answer> answers = concurrently(
					() -> api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE),
					() -> api.delete("/api/v1/auth/sessions/current", null, signedIn.string("accessToken")));

			assertThat(answers.get(0).status()).isIn(200, 401);
			assertThat(answers.get(1).status()).isEqualTo(204);
			assertThat(sessionState(signedIn)).isEqualTo("REVOKED/SIGNED_OUT");
			if (answers.get(0).status() == 200) {
				assertThat(api.refresh(answers.get(0).string("refreshToken"), IdentityApi.DEVICE).status())
					.isEqualTo(401);
			}
		}
	}

	@Test
	void aSignInOnTheSameDeviceRacingARefreshNeitherDeadlocksNorFails() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			nextRound();
			Answer signedIn = signIn(IdentityApi.DEVICE);
			clock.advance(properties.otp().resendInterval());
			Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
			String code = data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();

			List<Answer> answers = concurrently(
					() -> api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE),
					() -> api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE));

			assertThat(answers.get(0).status()).as("refresh, round %d", round).isIn(200, 401);
			assertThat(answers.get(1).status()).as("sign-in, round %d", round).isEqualTo(200);
			assertThat(sessionState(signedIn)).isEqualTo("REVOKED/REPLACED");
			assertThat(api.me(answers.get(1).string("accessToken")).status()).isEqualTo(200);
			if (answers.get(0).status() == 200) {
				assertThat(api.refresh(answers.get(0).string("refreshToken"), IdentityApi.DEVICE).status())
					.isEqualTo(401);
			}
		}
	}

	/**
	 * Moves past every per-phone send window, so each round of a race test can request codes. The
	 * session and refresh-token lifetimes are far longer than all rounds together.
	 */
	private void nextRound() {
		clock.advance(properties.otp().sendWindow());
	}

	/** Runs both calls at the same moment and returns their answers in order. */
	private static List<Answer> concurrently(Callable<Answer> first, Callable<Answer> second) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch start = new CountDownLatch(1);
			Future<Answer> one = executor.submit(() -> {
				start.await();
				return first.call();
			});
			Future<Answer> two = executor.submit(() -> {
				start.await();
				return second.call();
			});
			start.countDown();
			return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
		}
		finally {
			executor.shutdownNow();
		}
	}

	private Answer signIn(String device) {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String code = data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, device);
		assertThat(signedIn.status()).isEqualTo(200);
		return signedIn;
	}

	private String sessionState(Answer signedIn) {
		return data.jdbc().queryForObject("select status || '/' || revocation_reason from user_sessions where id = ?",
				String.class, UUID.fromString(signedIn.string("sessionId")));
	}

}
