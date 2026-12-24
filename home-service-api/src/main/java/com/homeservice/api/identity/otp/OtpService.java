package com.homeservice.api.identity.otp;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.identity.AccountType;
import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.persistence.OtpChallengeEntity;
import com.homeservice.api.identity.persistence.OtpChallengeEntity.Purpose;
import com.homeservice.api.identity.persistence.OtpChallengeRepository;
import com.homeservice.api.identity.persistence.OtpGuardEntity;
import com.homeservice.api.identity.persistence.OtpGuardRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Issues and verifies one-time codes, in the current market. See the package description for the
 * protections. Every operation on a phone first locks the phone's guard row, so concurrent
 * requests and guesses for one phone are handled one at a time and counted exactly.
 */
@Service
public class OtpService {

	private static final Logger log = LoggerFactory.getLogger(OtpService.class);

	private final OtpChallengeRepository challenges;

	private final OtpGuardRepository guards;

	private final OtpHashing hashing;

	private final OtpSender sender;

	private final ClientRateLimiter clientLimiter;

	private final IdentityProperties.Otp settings;

	private final Clock clock;

	OtpService(OtpChallengeRepository challenges, OtpGuardRepository guards, OtpHashing hashing, OtpSender sender,
			ClientRateLimiter clientLimiter, IdentityProperties properties, Clock clock) {
		this.challenges = challenges;
		this.guards = guards;
		this.hashing = hashing;
		this.sender = sender;
		this.clientLimiter = clientLimiter;
		this.settings = properties.otp();
		this.clock = clock;
	}

	/**
	 * Sends a new code to the phone. Earlier pending codes for the phone stop working. The code is
	 * handed to the sender after the challenge commits, so a slow gateway never holds the phone's
	 * guard lock; if the sender then fails, the caller gets its error and can ask again after the
	 * resend interval.
	 * @param accountId the account being re-verified, for {@link Purpose#STEP_UP}; {@code null} for sign-in
	 * @param clientAddress the requesting client's address, for the per-client limit
	 * @throws OtpThrottledException (429) if a limit is reached or the phone is locked
	 * @throws OtpDeliveryUnavailableException (503) if no channel can send the code
	 */
	@Transactional
	public IssuedChallenge request(String phoneNumber, AccountType accountType, Purpose purpose,
			@Nullable UUID accountId, @Nullable String language, String clientAddress) {
		UUID marketId = MarketScope.require();
		Instant now = clock.instant();
		if (!sender.isAvailable()) {
			throw new OtpDeliveryUnavailableException();
		}
		clientLimiter.acquire(ClientRateLimiter.Limit.CODE_REQUESTS, clientAddress, now);
		OtpGuardEntity guard = lockGuard(marketId, phoneNumber, now);
		Optional<Instant> lockedUntil = guard.lockedUntil(now);
		if (lockedUntil.isPresent()) {
			throw OtpThrottledException.locked(Duration.between(now, lockedUntil.get()));
		}
		Optional<OtpChallengeEntity> latest = challenges.findFirstByPhoneNumberOrderByCreatedAtDesc(phoneNumber);
		if (latest.isPresent()) {
			Instant resendAt = createdAt(latest.get()).plus(settings.resendInterval());
			if (now.isBefore(resendAt)) {
				throw OtpThrottledException.tooManyCodes(Duration.between(now, resendAt));
			}
		}
		List<OtpChallengeEntity> recent = challenges.findByPhoneNumberAndCreatedAtAfterOrderByCreatedAt(phoneNumber,
				now.minus(settings.sendWindow()));
		if (recent.size() >= settings.maxSendsPerPhone()) {
			Instant freeAt = createdAt(recent.get(recent.size() - settings.maxSendsPerPhone())).plus(settings.sendWindow());
			throw OtpThrottledException.tooManyCodes(Duration.between(now, freeAt));
		}
		challenges.findByPhoneNumberAndStatus(phoneNumber, OtpChallengeEntity.Status.PENDING)
			.forEach(OtpChallengeEntity::supersede);

		String code = hashing.generateCode(settings.codeLength());
		UUID nonce = UUID.randomUUID();
		OtpChallengeEntity challenge = challenges.save(new OtpChallengeEntity(phoneNumber, purpose, accountType, accountId,
				nonce, hashing.codeHash(nonce, code), settings.codeLength(), language, now.plus(settings.codeValidity())));
		UUID challengeId = Objects.requireNonNull(challenge.getId());
		sendAfterCommit(
				new OtpMessage(challengeId, marketId, phoneNumber, code, purpose, language, challenge.getExpiresAt()));
		log.info("OTP challenge {} issued for {}", challengeId, purpose);
		return new IssuedChallenge(challengeId, challenge.getExpiresAt(), now.plus(settings.resendInterval()),
				settings.codeLength());
	}

	/**
	 * Checks a code. A wrong code is counted against the challenge and the phone, and those counts
	 * are committed even though the method throws, so callers' transactions must also declare
	 * {@code noRollbackFor = OtpVerificationFailedException.class}.
	 * @param accountId for {@link Purpose#STEP_UP}, the account that must own the challenge;
	 * {@code null} for sign-in
	 * @throws OtpVerificationFailedException (401) for any code that cannot be accepted
	 * @param clientAddress the verifying client's address, for the per-client limit
	 * @throws OtpThrottledException (429) if the phone is locked or the client has tried too many codes
	 * @throws RateLimiterUnavailableException (503) if the per-client limit cannot be checked
	 */
	@Transactional(noRollbackFor = OtpVerificationFailedException.class)
	public VerifiedChallenge verify(UUID challengeId, String code, Purpose purpose, @Nullable UUID accountId,
			String clientAddress) {
		MarketScope.require();
		Instant now = clock.instant();
		clientLimiter.acquire(ClientRateLimiter.Limit.CODE_VERIFICATIONS, clientAddress, now);
		String phoneNumber = challenges.findPhoneNumberById(challengeId)
			.orElseThrow(OtpVerificationFailedException::new);
		OtpGuardEntity guard = guards.findWithLockByPhoneNumber(phoneNumber)
			.orElseThrow(OtpVerificationFailedException::new);
		OtpChallengeEntity challenge = challenges.findWithLockById(challengeId)
			.orElseThrow(OtpVerificationFailedException::new);
		Optional<Instant> lockedUntil = guard.lockedUntil(now);
		if (lockedUntil.isPresent()) {
			throw OtpThrottledException.locked(Duration.between(now, lockedUntil.get()));
		}
		if (!challenge.isOpen(now) || challenge.getPurpose() != purpose
				|| !Objects.equals(challenge.getAccountId().orElse(null), accountId)) {
			throw new OtpVerificationFailedException();
		}
		if (!hashing.matches(challenge.getCodeNonce(), code, challenge.getCodeHash())) {
			challenge.recordFailedAttempt(settings.maxAttemptsPerChallenge());
			boolean locked = guard.recordFailedAttempt(now, settings.maxFailedAttemptsPerPhone(),
					settings.failedAttemptsWindow(), settings.lockoutDuration());
			log.info("Wrong code for OTP challenge {} ({} of {} attempts){}", challengeId, challenge.getFailedAttempts(),
					settings.maxAttemptsPerChallenge(), locked ? "; the phone is now locked" : "");
			throw new OtpVerificationFailedException();
		}
		challenge.markVerified(now);
		guard.recordSuccess();
		log.info("OTP challenge {} verified", challengeId);
		return new VerifiedChallenge(challengeId, phoneNumber, challenge.getAccountType(), now);
	}

	private void sendAfterCommit(OtpMessage message) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			sender.send(message);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			@Override
			public void afterCommit() {
				sender.send(message);
			}

		});
	}

	private OtpGuardEntity lockGuard(UUID marketId, String phoneNumber, Instant now) {
		guards.insertIfAbsent(UuidV7.next(), marketId, phoneNumber, now);
		return guards.findWithLockByPhoneNumber(phoneNumber)
			.orElseThrow(() -> new IllegalStateException("The OTP guard row was not created"));
	}

	private static Instant createdAt(OtpChallengeEntity challenge) {
		return Objects.requireNonNull(challenge.getCreatedAt(), "createdAt");
	}

}
