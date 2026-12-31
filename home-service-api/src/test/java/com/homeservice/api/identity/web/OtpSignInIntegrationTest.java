package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.shared.time.TestClock;

/**
 * Phone OTP sign-in over HTTP, and the brute-force protections (acceptance criterion: an OTP
 * cannot be brute-forced). The limits are read from the settings, so the tests follow the
 * illustrative values when the owner changes them.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OtpSignInIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T09:00:00Z");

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

	IdentityProperties.Otp otp;

	@BeforeEach
	void setUp() {
		api = new IdentityApi(port);
		data = IdentityTestData.from(context);
		data.reset();
		otp = properties.otp();
		clock.fixAt(T0);
	}

	@AfterEach
	void tearDown() {
		clock.useSystemTime();
		data.reset();
	}

	@Test
	void aVerifiedCodeCreatesTheAccountAndStartsASession() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(challenge.status()).isEqualTo(202);
		assertThat(challenge.json()).containsEntry("codeLength", otp.codeLength())
			.containsEntry("expiresAt", T0.plus(otp.codeValidity()).toString())
			.containsEntry("resendAvailableAt", T0.plus(otp.resendInterval()).toString());

		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE);

		assertThat(signedIn.status()).isEqualTo(200);
		assertThat(signedIn.json()).containsEntry("tokenType", "Bearer")
			.containsEntry("accountType", "CUSTOMER")
			.containsEntry("expiresIn", (int) properties.tokens().accessTokenLifetime().toSeconds());
		assertThat(signedIn.string("refreshToken")).startsWith("hsrt_");
		Answer me = api.me(signedIn.string("accessToken"));
		assertThat(me.status()).isEqualTo(200);
		assertThat(me.json()).containsEntry("principalType", "CUSTOMER")
			.containsEntry("id", signedIn.string("accountId"))
			.containsEntry("marketId", data.market("ET").toString())
			.containsEntry("sessionId", signedIn.string("sessionId"))
			.containsEntry("authenticationMethods", List.of("otp"));
	}

	@Test
	void signingInAgainUsesTheSameAccountAndACustomerAndAProviderAreSeparateAccounts() {
		String first = signIn(IdentityApi.PHONE, "CUSTOMER").string("accountId");
		clock.advance(otp.resendInterval());
		String again = signIn(IdentityApi.PHONE, "CUSTOMER").string("accountId");
		clock.advance(otp.resendInterval());
		String provider = signIn(IdentityApi.PHONE, "PROVIDER").string("accountId");

		assertThat(again).isEqualTo(first);
		assertThat(provider).isNotEqualTo(first);
	}

	@Test
	void codesAndRefreshTokensAreStoredOnlyAsHashes() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String code = code(challenge);
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE);

		String codeHash = data.jdbc().queryForObject("select code_hash from otp_challenges", String.class);
		String tokenHash = data.jdbc().queryForObject("select token_hash from refresh_tokens", String.class);
		assertThat(codeHash).hasSize(64).doesNotContain(code);
		assertThat(tokenHash).hasSize(64).isNotEqualTo(signedIn.string("refreshToken"));
	}

	@Test
	void aChallengeAcceptsOnlyTheConfiguredNumberOfWrongCodesAfterWhichEvenTheRightCodeFails() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String id = challenge.string("challengeId");
		String code = code(challenge);

		for (int attempt = 0; attempt < otp.maxAttemptsPerChallenge(); attempt++) {
			Answer wrong = api.verifyCode(id, wrongCode(code), IdentityApi.DEVICE);
			assertThat(wrong.status()).isEqualTo(401);
			assertThat(wrong.json()).containsEntry("detail", "The code is not valid.");
		}

		assertThat(api.verifyCode(id, code, IdentityApi.DEVICE).status()).isEqualTo(401);
		assertThat(challengeState(id)).containsEntry("status", "EXHAUSTED")
			.containsEntry("failed_attempts", otp.maxAttemptsPerChallenge());
	}

	@Test
	void wrongCodesAcrossChallengesLockThePhoneUntilTheLockoutEnds() {
		int failures = 0;
		String lastCode = "";
		while (failures < otp.maxFailedAttemptsPerPhone()) {
			Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
			assertThat(challenge.status()).isEqualTo(202);
			lastCode = code(challenge);
			int perChallenge = Math.min(otp.maxAttemptsPerChallenge(), otp.maxFailedAttemptsPerPhone() - failures);
			for (int i = 0; i < perChallenge; i++) {
				assertThat(api.verifyCode(challenge.string("challengeId"), wrongCode(lastCode), IdentityApi.DEVICE).status())
					.isEqualTo(401);
				failures++;
			}
			clock.advance(otp.resendInterval());
		}

		Answer locked = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(locked.status()).isEqualTo(429);
		assertThat(locked.json()).containsEntry("detail", "Too many wrong codes. Try again later.");
		assertThat(Long.parseLong(locked.headers().getFirst("Retry-After"))).isPositive()
			.isLessThanOrEqualTo(otp.lockoutDuration().toSeconds());
		assertThat(api.requestCode("+251900000102", "CUSTOMER").status()).as("another phone is not locked").isEqualTo(202);

		clock.advance(otp.lockoutDuration());
		clock.advance(otp.sendWindow());
		Answer afterLockout = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(afterLockout.status()).isEqualTo(202);
		assertThat(api.verifyCode(afterLockout.string("challengeId"), code(afterLockout), IdentityApi.DEVICE).status())
			.isEqualTo(200);
	}

	@Test
	void aLockedPhoneCannotVerifyEvenAPendingChallengeWithTheRightCode() {
		Answer pending = null;
		int failures = 0;
		while (failures < otp.maxFailedAttemptsPerPhone()) {
			Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
			int perChallenge = Math.min(otp.maxAttemptsPerChallenge() - 1, otp.maxFailedAttemptsPerPhone() - failures);
			for (int i = 0; i < perChallenge; i++) {
				api.verifyCode(challenge.string("challengeId"), wrongCode(code(challenge)), IdentityApi.DEVICE);
				failures++;
			}
			pending = challenge;
			if (failures < otp.maxFailedAttemptsPerPhone()) {
				clock.advance(otp.resendInterval());
			}
		}

		Answer answer = api.verifyCode(pending.string("challengeId"), code(pending), IdentityApi.DEVICE);
		assertThat(answer.status()).isEqualTo(429);
		assertThat(answer.headers().getFirst("Retry-After")).isNotNull();
	}

	@Test
	void concurrentGuessesCannotExceedTheAttemptsOfAChallenge() throws Exception {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String id = challenge.string("challengeId");
		String code = code(challenge);
		int guesses = otp.maxAttemptsPerChallenge() * 4;

		List<Callable<Integer>> attempts = new ArrayList<>();
		for (int i = 0; i < guesses; i++) {
			attempts.add(() -> api.verifyCode(id, wrongCode(code), IdentityApi.DEVICE).status());
		}
		List<Integer> statuses = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(guesses)) {
			for (Future<Integer> result : executor.invokeAll(attempts)) {
				statuses.add(result.get());
			}
		}

		assertThat(statuses).containsOnly(401);
		assertThat(challengeState(id)).containsEntry("status", "EXHAUSTED")
			.containsEntry("failed_attempts", otp.maxAttemptsPerChallenge());
		assertThat(api.verifyCode(id, code, IdentityApi.DEVICE).status()).isEqualTo(401);
	}

	@Test
	void aNewCodeIsRefusedUntilTheResendIntervalHasPassedAndThenReplacesTheOldOne() {
		Answer first = api.requestCode(IdentityApi.PHONE, "CUSTOMER");

		Answer tooSoon = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(tooSoon.status()).isEqualTo(429);
		assertThat(tooSoon.headers().getFirst("Retry-After")).isEqualTo(Long.toString(otp.resendInterval().toSeconds()));

		clock.advance(otp.resendInterval());
		Answer second = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(second.status()).isEqualTo(202);
		assertThat(api.verifyCode(first.string("challengeId"), code(first), IdentityApi.DEVICE).status())
			.as("the superseded code").isEqualTo(401);
		assertThat(api.verifyCode(second.string("challengeId"), code(second), IdentityApi.DEVICE).status())
			.isEqualTo(200);
	}

	@Test
	void aPhoneGetsOnlyTheConfiguredNumberOfCodesPerWindow() {
		for (int i = 0; i < otp.maxSendsPerPhone(); i++) {
			assertThat(api.requestCode(IdentityApi.PHONE, "CUSTOMER").status()).isEqualTo(202);
			clock.advance(otp.resendInterval());
		}

		Answer refused = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		assertThat(refused.status()).isEqualTo(429);
		assertThat(refused.json()).containsEntry("detail", "Too many codes were requested. Try again later.");
	}

	@Test
	void aClientAddressGetsOnlyTheConfiguredNumberOfCodesPerWindow() {
		for (int i = 0; i < otp.maxSendsPerClient(); i++) {
			assertThat(api.requestCode(String.format("+2519%08d", 1000 + i), "CUSTOMER").status()).isEqualTo(202);
		}

		Answer refused = api.requestCode("+251900009999", "CUSTOMER");
		assertThat(refused.status()).isEqualTo(429);
		assertThat(refused.headers().getFirst("Retry-After")).isNotNull();

		clock.advance(otp.clientSendWindow());
		assertThat(api.requestCode("+251900009999", "CUSTOMER").status()).isEqualTo(202);
	}

	@Test
	void aForwardedForHeaderDoesNotChangeTheClient() {
		for (int i = 0; i < otp.maxSendsPerClient(); i++) {
			assertThat(requestCodeForwardedFor(String.format("+2519%08d", 2000 + i), "198.51.100." + i).status())
				.isEqualTo(202);
		}

		assertThat(requestCodeForwardedFor("+251900009999", "203.0.113.77").status()).isEqualTo(429);
	}

	@Test
	void twoVisitorsBehindTheWebsiteServerHaveTheirOwnCodeBudgets() {
		for (int i = 0; i < otp.maxSendsPerClient(); i++) {
			assertThat(requestCode(String.format("+2519%08d", 3000 + i),
					IdentityApi.website(IdentityApi.WEBSITE_KEY, "192.0.2.10")).status()).isEqualTo(202);
		}

		Answer refused = requestCode("+251900009998", IdentityApi.website(IdentityApi.WEBSITE_KEY, "192.0.2.10"));
		assertThat(refused.status()).isEqualTo(429);
		assertThat(refused.headers().getFirst("Retry-After")).isNotNull();
		// Another visitor, and the connection itself, are counted apart.
		assertThat(requestCode("+251900009997", IdentityApi.website(IdentityApi.WEBSITE_KEY, "192.0.2.11")).status())
			.isEqualTo(202);
		assertThat(api.requestCode("+251900009996", "CUSTOMER").status()).isEqualTo(202);
	}

	@Test
	void aForwardedClientAddressWithoutAValidServiceKeyIsIgnored() {
		// Half the budget with no key, half with a forged one, each from a different claimed address:
		// all of it is the connection's.
		int half = otp.maxSendsPerClient() / 2;
		for (int i = 0; i < otp.maxSendsPerClient(); i++) {
			Map<String, String> headers = (i < half) ? Map.of("X-Client-IP", "198.51.100." + i)
					: IdentityApi.website("test-website-service-key-forged-0001", "198.51.100." + i);
			// A wrong key is not an error: the request is served as one without it.
			assertThat(requestCode(String.format("+2519%08d", 4000 + i), headers).status()).isEqualTo(202);
		}

		assertThat(requestCode("+251900009999", IdentityApi.website("test-website-service-key-forged-0001",
				"203.0.113.88")).status()).isEqualTo(429);
		assertThat(api.requestCode("+251900009998", "CUSTOMER").status()).isEqualTo(429);
		// The real key still counts its visitors apart.
		assertThat(requestCode("+251900009997", IdentityApi.website(IdentityApi.WEBSITE_KEY, "203.0.113.88")).status())
			.isEqualTo(202);
	}

	@Test
	void twoVisitorsBehindTheWebsiteServerHaveTheirOwnVerificationBudgets() {
		Map<String, String> first = IdentityApi.website(IdentityApi.WEBSITE_KEY, "2001:db8:1::10");
		for (int i = 0; i < otp.maxVerificationsPerClient(); i++) {
			assertThat(verifyCode(UUID.randomUUID(), first).status()).isEqualTo(401);
		}

		assertThat(verifyCode(UUID.randomUUID(), first).status()).isEqualTo(429);
		assertThat(verifyCode(UUID.randomUUID(), IdentityApi.website(IdentityApi.WEBSITE_KEY, "2001:db8:2::10"))
			.status()).isEqualTo(401);
		assertThat(api.verifyCode(UUID.randomUUID(), "000000", IdentityApi.DEVICE).status()).isEqualTo(401);
		// Without the key the claimed address is ignored, so the connection's budget is not the first visitor's.
		assertThat(verifyCode(UUID.randomUUID(), Map.of("X-Client-IP", "2001:db8:1::10")).status()).isEqualTo(401);
	}

	@Test
	void aClientMayTryOnlyTheConfiguredNumberOfCodesPerWindowAcrossPhones() {
		for (int i = 0; i < otp.maxVerificationsPerClient(); i++) {
			assertThat(api.verifyCode(UUID.randomUUID(), "000000", IdentityApi.DEVICE).status()).isEqualTo(401);
		}

		Answer refused = api.verifyCode(UUID.randomUUID(), "000000", IdentityApi.DEVICE);
		assertThat(refused.status()).isEqualTo(429);
		assertThat(refused.json()).containsEntry("detail", "Too many codes were tried. Try again later.");
		assertThat(refused.headers().getFirst("Retry-After")).isNotNull();

		clock.advance(otp.clientVerificationWindow());
		assertThat(api.verifyCode(UUID.randomUUID(), "000000", IdentityApi.DEVICE).status()).isEqualTo(401);
	}

	@Test
	void aCodeVerifiedForADisabledAccountStaysUsed() {
		signIn(IdentityApi.PHONE, "CUSTOMER");
		clock.advance(otp.resendInterval());
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		String code = code(challenge);
		data.jdbc().update("update user_accounts set status = 'DISABLED'");

		assertThat(api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE).status()).isEqualTo(403);

		assertThat(data.jdbc().queryForObject("select status from otp_challenges where id = ?", String.class,
				UUID.fromString(challenge.string("challengeId")))).isEqualTo("VERIFIED");
		assertThat(api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE).status()).isEqualTo(401);
	}

	@Test
	void anExpiredCodeIsRefused() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		clock.advance(otp.codeValidity());

		assertThat(api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE).status())
			.isEqualTo(401);
	}

	@Test
	void aChallengeOfAnotherMarketIsNotFound() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");

		Answer answer = api.post("/api/v1/auth/otp/verifications", Map.of("challengeId", challenge.string("challengeId"),
				"code", code(challenge), "deviceId", IdentityApi.DEVICE), "UG", null);

		assertThat(answer.status()).isEqualTo(401);
	}

	@Test
	void signInNeedsTheMarketHeaderAndAValidPhoneNumber() {
		Answer noMarket = api.post("/api/v1/auth/otp/challenges",
				Map.of("phoneNumber", IdentityApi.PHONE, "accountType", "CUSTOMER"), null, null);
		assertThat(noMarket.status()).isEqualTo(400);
		assertThat(noMarket.json()).containsEntry("detail", "The X-Market header is required.");

		assertThat(api.requestCode("0911000000", "CUSTOMER").status()).isEqualTo(400);
		assertThat(api.requestCode(IdentityApi.PHONE, "STAFF").status()).isEqualTo(400);
	}

	@Test
	void onlyValidNumbersThatCanReceiveTheCodeMaySignIn() {
		Answer invalid = api.requestCode("+251100000000", "CUSTOMER");
		assertThat(invalid.status()).isEqualTo(400);
		assertThat(invalid.json()).containsEntry("detail", "Not a valid phone number.");

		Answer fixedLine = api.requestCode("+251111000101", "CUSTOMER");
		assertThat(fixedLine.status()).isEqualTo(400);
		assertThat(fixedLine.json()).containsEntry("detail", "This phone number cannot be used to sign in.");

		Answer foreignMobile = api.requestCode("+256712000101", "CUSTOMER");
		assertThat(foreignMobile.status()).isEqualTo(202);
		assertThat(data.jdbc().queryForList("select phone_number from otp_challenges", String.class))
			.containsExactly("+256712000101");
	}

	@Test
	void phoneNumbersCodesAndTokensNeverReachTheLogs(CapturedOutput output) {
		String phone = "+251900000177";
		Answer challenge = api.requestCode(phone, "CUSTOMER");
		String code = code(challenge);
		api.verifyCode(challenge.string("challengeId"), wrongCode(code), IdentityApi.DEVICE);
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, IdentityApi.DEVICE);
		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);
		api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);

		assertThat(output.getAll()).doesNotContain(phone)
			.doesNotContain(phone.substring(1))
			.doesNotContain(signedIn.string("refreshToken"))
			.doesNotContain(signedIn.string("accessToken"))
			.doesNotContain(refreshed.string("refreshToken"))
			.doesNotContainPattern("(?<![0-9])" + code + "(?![0-9])");
	}

	private Answer signIn(String phone, String accountType) {
		Answer challenge = api.requestCode(phone, accountType);
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE);
		assertThat(signedIn.status()).isEqualTo(200);
		return signedIn;
	}

	private String code(Answer challenge) {
		return data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
	}

	private Map<String, Object> challengeState(String id) {
		return data.jdbc().queryForMap("select status, failed_attempts from otp_challenges where id = ?", UUID.fromString(id));
	}

	/** A code of the same length that is certainly wrong. */
	private Answer requestCode(String phone, Map<String, String> headers) {
		return api.exchange(HttpMethod.POST, "/api/v1/auth/otp/challenges",
				Map.of("phoneNumber", phone, "accountType", "CUSTOMER"), "ET", null, headers);
	}

	private Answer verifyCode(UUID challengeId, Map<String, String> headers) {
		return api.exchange(HttpMethod.POST, "/api/v1/auth/otp/verifications",
				Map.of("challengeId", challengeId, "code", "000000", "deviceId", IdentityApi.DEVICE), "ET", null, headers);
	}

	private Answer requestCodeForwardedFor(String phone, String forwardedFor) {
		return api.exchange(HttpMethod.POST, "/api/v1/auth/otp/challenges",
				Map.of("phoneNumber", phone, "accountType", "CUSTOMER"), "ET", null,
				Map.of("X-Forwarded-For", forwardedFor, "Forwarded", "for=" + forwardedFor));
	}

	static String wrongCode(String code) {
		char first = code.charAt(0);
		return (first == '9' ? '0' : (char) (first + 1)) + code.substring(1);
	}

}
