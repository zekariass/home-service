package com.homeservice.api.identity.config;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import com.homeservice.api.markets.PhoneNumberKind;

/**
 * Settings of the identity module, {@code home-service.identity} in {@code application.yaml}.
 * <p>
 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 1). The design asks
 * for OTP rate limits and lockout, short-lived tokens, rotating refresh tokens and fresh
 * verification for sensitive actions (§11, §15.10, §16), but sets no numbers. Every number in
 * {@code application.yaml} is an illustrative placeholder until the owner confirms it.
 * @param generateMissingSecrets generate throwaway secrets at start-up when none are configured.
 * Only for the local and test profiles; refused in staging and prod.
 */
@ConfigurationProperties("home-service.identity")
public record IdentityProperties(boolean generateMissingSecrets, Otp otp, SignInPhones signInPhones, Tokens tokens,
		StepUp stepUp) {

	public IdentityProperties {
		Objects.requireNonNull(signInPhones, "home-service.identity.sign-in-phones");
		Objects.requireNonNull(otp, "home-service.identity.otp");
		Objects.requireNonNull(tokens, "home-service.identity.tokens");
		Objects.requireNonNull(stepUp, "home-service.identity.step-up");
	}

	/** Which adapter sends OTP codes. */
	public enum Sender {

		/** Keeps codes in memory for tests; sends nothing. Only allowed in the local and test profiles. */
		FAKE,

		/** No SMS channel: requesting a code answers 503. The default until P0.14 and P1.G2. */
		DISABLED

	}

	/**
	 * OTP codes, attempts, lockout and send limits.
	 * @param sender the adapter that sends codes
	 * @param codeLength digits per code
	 * @param codeValidity how long a code works
	 * @param maxAttemptsPerChallenge wrong codes after which a challenge is exhausted
	 * @param maxFailedAttemptsPerPhone wrong codes for one phone, across challenges, within
	 * {@code failedAttemptsWindow}, after which the phone is locked
	 * @param failedAttemptsWindow the window for {@code maxFailedAttemptsPerPhone}
	 * @param lockoutDuration how long a locked phone gets no codes and no verifications
	 * @param resendInterval the least time between two codes for one phone
	 * @param maxSendsPerPhone codes for one phone within {@code sendWindow}
	 * @param sendWindow the window for {@code maxSendsPerPhone}
	 * @param maxSendsPerClient codes requested from one client address within
	 * {@code clientSendWindow} (counted in Redis)
	 * @param clientSendWindow the window for {@code maxSendsPerClient}
	 * @param maxVerificationsPerClient codes tried from one client address within
	 * {@code clientVerificationWindow}, across all phones (counted in Redis)
	 * @param clientVerificationWindow the window for {@code maxVerificationsPerClient}
	 * @param hashKey Base64 key, at least 32 bytes, for the HMAC of codes and of client addresses;
	 * from the secrets manager ({@code IDENTITY_OTP_HASH_KEY})
	 */
	public record Otp(Sender sender, int codeLength, Duration codeValidity, int maxAttemptsPerChallenge,
			int maxFailedAttemptsPerPhone, Duration failedAttemptsWindow, Duration lockoutDuration,
			Duration resendInterval, int maxSendsPerPhone, Duration sendWindow, int maxSendsPerClient,
			Duration clientSendWindow, int maxVerificationsPerClient, Duration clientVerificationWindow,
			@Nullable String hashKey) {

		public Otp {
			Objects.requireNonNull(sender, "home-service.identity.otp.sender");
			requireBetween("code-length", codeLength, 4, 10);
			requirePositive("code-validity", codeValidity);
			requireBetween("max-attempts-per-challenge", maxAttemptsPerChallenge, 1, 20);
			requireBetween("max-failed-attempts-per-phone", maxFailedAttemptsPerPhone, 1, 1000);
			requirePositive("failed-attempts-window", failedAttemptsWindow);
			requirePositive("lockout-duration", lockoutDuration);
			Objects.requireNonNull(resendInterval, "home-service.identity.otp.resend-interval");
			requireBetween("max-sends-per-phone", maxSendsPerPhone, 1, 1000);
			requirePositive("send-window", sendWindow);
			requireBetween("max-sends-per-client", maxSendsPerClient, 1, 1_000_000);
			requirePositive("client-send-window", clientSendWindow);
			requireBetween("max-verifications-per-client", maxVerificationsPerClient, 1, 1_000_000);
			requirePositive("client-verification-window", clientVerificationWindow);
		}

	}

	/**
	 * Token issuance.
	 * @param issuer the {@code iss} of every access token
	 * @param accessTokenLifetime lifetime of a customer's or provider's access token
	 * @param staffAccessTokenLifetime lifetime of a staff access token (staff get no refresh token
	 * until D5 settles how staff sessions work)
	 * @param refreshTokenLifetime how long an unused refresh token works (idle timeout)
	 * @param sessionLifetime the absolute limit of a session, whatever the refreshes
	 * @param signingKey RSA private key (PKCS#8 PEM, at least 2048 bits) that signs access tokens;
	 * from the secrets manager ({@code IDENTITY_TOKEN_SIGNING_KEY})
	 * @param signingKeyId the {@code kid} of the signing key; derived from the key when blank
	 */
	public record Tokens(String issuer, Duration accessTokenLifetime, Duration staffAccessTokenLifetime,
			Duration refreshTokenLifetime, Duration sessionLifetime, @Nullable String signingKey,
			@Nullable String signingKeyId) {

		public Tokens {
			Objects.requireNonNull(issuer, "home-service.identity.tokens.issuer");
			requirePositive("access-token-lifetime", accessTokenLifetime);
			requirePositive("staff-access-token-lifetime", staffAccessTokenLifetime);
			requirePositive("refresh-token-lifetime", refreshTokenLifetime);
			requirePositive("session-lifetime", sessionLifetime);
			if (refreshTokenLifetime.compareTo(sessionLifetime) > 0) {
				throw new IllegalArgumentException(
						"home-service.identity.tokens.refresh-token-lifetime must not exceed session-lifetime");
			}
		}

	}

	/**
	 * Which valid phone numbers may sign in.
	 * <p>
	 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 7). The design
	 * has diaspora customers (§6.9) but does not say whether they sign in with a foreign number,
	 * or which kinds of line may receive codes. Both settings are illustrative.
	 * @param acceptedKinds the kinds of line a sign-in code may be sent to; codes go by SMS
	 * @param acceptOtherCountries whether a number of another country than the market may sign in
	 */
	public record SignInPhones(Set<PhoneNumberKind> acceptedKinds, boolean acceptOtherCountries) {

		public SignInPhones {
			if (acceptedKinds == null || acceptedKinds.isEmpty()) {
				throw new IllegalArgumentException("home-service.identity.sign-in-phones.accepted-kinds must not be empty");
			}
			acceptedKinds = Set.copyOf(acceptedKinds);
		}

	}

	/** @param maxAge how long after a verification a sensitive action is allowed without another one */
	public record StepUp(Duration maxAge) {

		public StepUp {
			requirePositive("step-up.max-age", maxAge);
		}

	}

	private static void requireBetween(String name, int value, int min, int max) {
		if (value < min || value > max) {
			throw new IllegalArgumentException(
					"home-service.identity." + name + " must be between " + min + " and " + max + ": " + value);
		}
	}

	private static void requirePositive(String name, @Nullable Duration value) {
		if (value == null || value.isNegative() || value.isZero()) {
			throw new IllegalArgumentException("home-service.identity." + name + " must be a positive duration");
		}
	}

}
