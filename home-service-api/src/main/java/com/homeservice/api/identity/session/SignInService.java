package com.homeservice.api.identity.session;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.identity.AccountType;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.persistence.OtpChallengeEntity.Purpose;
import com.homeservice.api.identity.persistence.UserAccountEntity;
import com.homeservice.api.identity.persistence.UserAccountRepository;
import com.homeservice.api.identity.otp.IssuedChallenge;
import com.homeservice.api.identity.otp.OtpService;
import com.homeservice.api.identity.otp.OtpVerificationFailedException;
import com.homeservice.api.identity.otp.VerifiedChallenge;

/**
 * Customer and provider sign-in with a phone OTP, and step-up re-verification. The account is
 * created when its phone is first verified: customers register this way, and provider applicants
 * apply through the app (Design §6.1, §7.3). Whether a provider may work is the provider module's
 * business, not identity's.
 */
@Service
public class SignInService {

	private final OtpService otp;

	private final UserAccountRepository accounts;

	private final SessionService sessions;

	private final SignInPhoneNumbers phoneNumbers;

	SignInService(OtpService otp, UserAccountRepository accounts, SessionService sessions,
			SignInPhoneNumbers phoneNumbers) {
		this.otp = otp;
		this.accounts = accounts;
		this.sessions = sessions;
		this.phoneNumbers = phoneNumbers;
	}

	/**
	 * Sends a sign-in code. The answer does not depend on whether the phone has an account.
	 * @throws com.homeservice.api.markets.InvalidPhoneNumberException (400) if it is not a valid phone number
	 * @throws PhoneNumberNotAcceptedException (400) if the number may not sign in
	 */
	public IssuedChallenge requestSignIn(String phoneNumber, AccountType accountType, @Nullable String language,
			String clientAddress) {
		return otp.request(phoneNumbers.accept(phoneNumber), accountType, Purpose.SIGN_IN, null, language,
				clientAddress);
	}

	/**
	 * Verifies a sign-in code and starts a session on the device. Wrong codes stay counted, and a
	 * code verified for a disabled account stays used.
	 * @throws OtpVerificationFailedException (401) if the code cannot be accepted
	 * @throws AccountDisabledException (403) if the phone's account is disabled
	 */
	@Transactional(noRollbackFor = { OtpVerificationFailedException.class, AccountDisabledException.class })
	public IssuedSession verifySignIn(UUID challengeId, String code, String deviceId, String clientAddress) {
		VerifiedChallenge verified = otp.verify(challengeId, code, Purpose.SIGN_IN, null, clientAddress);
		UserAccountEntity account = accounts
			.findByAccountTypeAndPhoneNumber(verified.accountType(), verified.phoneNumber())
			.orElseGet(() -> accounts.save(new UserAccountEntity(verified.accountType(), verified.phoneNumber())));
		if (!account.isActive()) {
			throw new AccountDisabledException();
		}
		return sessions.start(account, deviceId);
	}

	/** Sends a step-up code to the signed-in customer's or provider's own phone. */
	@Transactional
	public IssuedChallenge requestStepUp(AuthenticatedUser user, String clientAddress) {
		UserAccountEntity account = activeAccount(user);
		return otp.request(account.getPhoneNumber(), account.getAccountType(), Purpose.STEP_UP, account.getId(), null,
				clientAddress);
	}

	/**
	 * Verifies a step-up code: the session counts as freshly verified, and the returned access
	 * token carries the new verification time.
	 * @throws OtpVerificationFailedException (401) if the code cannot be accepted
	 */
	@Transactional(noRollbackFor = OtpVerificationFailedException.class)
	public IssuedAccessToken verifyStepUp(AuthenticatedUser user, UUID challengeId, String code,
			String clientAddress) {
		UserAccountEntity account = activeAccount(user);
		otp.verify(challengeId, code, Purpose.STEP_UP, account.getId(), clientAddress);
		return sessions.markVerified(Objects.requireNonNull(user.sessionId(), "sessionId"));
	}

	private UserAccountEntity activeAccount(AuthenticatedUser user) {
		return accounts.findById(user.id())
			.filter(UserAccountEntity::isActive)
			.orElseThrow(AccountDisabledException::new);
	}

}
