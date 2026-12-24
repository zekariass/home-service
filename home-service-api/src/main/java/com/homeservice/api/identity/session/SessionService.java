package com.homeservice.api.identity.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.persistence.RefreshTokenEntity;
import com.homeservice.api.identity.persistence.RefreshTokenRepository;
import com.homeservice.api.identity.persistence.UserAccountEntity;
import com.homeservice.api.identity.persistence.UserAccountRepository;
import com.homeservice.api.identity.persistence.UserSessionEntity;
import com.homeservice.api.identity.persistence.UserSessionEntity.RevocationReason;
import com.homeservice.api.identity.persistence.UserSessionRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Sessions and their rotating refresh tokens, in the current market. A session is bound to the
 * device that signed in; its refresh tokens form one family, and a sign of theft (a used token
 * presented again, or a token presented from another device) revokes the whole family.
 * <p>
 * Lock order, everywhere: the session row first, then its refresh tokens. So a refresh racing a
 * sign-out, a replacement or a reuse of the same token waits instead of deadlocking.
 */
@Service
public class SessionService {

	/** Lets secret scanners recognise a leaked refresh token. */
	static final String REFRESH_TOKEN_PREFIX = "hsrt_";

	private static final int REFRESH_TOKEN_BYTES = 32;

	private static final Logger log = LoggerFactory.getLogger(SessionService.class);

	private final UserSessionRepository sessions;

	private final RefreshTokenRepository refreshTokens;

	private final UserAccountRepository accounts;

	private final AccessTokenIssuer accessTokens;

	private final IdentityProperties.Tokens settings;

	private final Clock clock;

	private final SecureRandom random = new SecureRandom();

	SessionService(UserSessionRepository sessions, RefreshTokenRepository refreshTokens, UserAccountRepository accounts,
			AccessTokenIssuer accessTokens, IdentityProperties properties, Clock clock) {
		this.sessions = sessions;
		this.refreshTokens = refreshTokens;
		this.accounts = accounts;
		this.accessTokens = accessTokens;
		this.settings = properties.tokens();
		this.clock = clock;
	}

	/**
	 * Starts a session for an account that has just proved its phone. An active session of the same
	 * account on the same device is replaced.
	 */
	@Transactional
	public IssuedSession start(UserAccountEntity account, String deviceId) {
		MarketScope.require();
		Instant now = clock.instant();
		UUID accountId = Objects.requireNonNull(account.getId(), "accountId");
		sessions.findWithLockByAccountIdAndDeviceIdAndStatus(accountId, deviceId, UserSessionEntity.Status.ACTIVE)
			.forEach(previous -> revoke(previous, RevocationReason.REPLACED, now));
		UserSessionEntity session = sessions.save(new UserSessionEntity(accountId, deviceId, now,
				now.plus(settings.sessionLifetime())));
		log.info("Session {} started", session.getId());
		return issue(account, session, now);
	}

	/**
	 * Exchanges a refresh token for new tokens. The token presented is used up. A used token
	 * presented again, or a token presented from another device, revokes the session; that
	 * revocation commits even though the method throws.
	 * @throws RefreshRejectedException (401) for any token that cannot be used
	 */
	@Transactional(noRollbackFor = RefreshRejectedException.class)
	public IssuedSession refresh(String refreshToken, String deviceId) {
		MarketScope.require();
		Instant now = clock.instant();
		String tokenHash = hash(refreshToken);
		UUID sessionId = refreshTokens.findSessionIdByTokenHash(tokenHash).orElseThrow(RefreshRejectedException::new);
		UserSessionEntity session = sessions.findWithLockById(sessionId).orElseThrow(RefreshRejectedException::new);
		RefreshTokenEntity token = refreshTokens.findWithLockByTokenHash(tokenHash)
			.filter(found -> found.getSessionId().equals(sessionId))
			.orElseThrow(RefreshRejectedException::new);
		if (session.getStatus() == UserSessionEntity.Status.REVOKED) {
			throw new RefreshRejectedException();
		}
		if (token.getStatus() == RefreshTokenEntity.Status.USED) {
			revoke(session, RevocationReason.REFRESH_TOKEN_REUSED, now);
			log.warn("A used refresh token of session {} was presented again: the session is revoked", session.getId());
			throw new RefreshRejectedException();
		}
		if (token.getStatus() != RefreshTokenEntity.Status.ACTIVE) {
			throw new RefreshRejectedException();
		}
		if (!session.getDeviceId().equals(deviceId)) {
			revoke(session, RevocationReason.DEVICE_MISMATCH, now);
			log.warn("A refresh token of session {} was presented from another device: the session is revoked",
					session.getId());
			throw new RefreshRejectedException();
		}
		if (token.isExpired(now) || !session.isActive(now)) {
			throw new RefreshRejectedException();
		}
		UserAccountEntity account = accounts.findById(session.getAccountId()).orElseThrow(RefreshRejectedException::new);
		if (!account.isActive()) {
			revoke(session, RevocationReason.ACCOUNT_DISABLED, now);
			throw new RefreshRejectedException();
		}
		token.markUsed(now);
		return issue(account, session, now);
	}

	/** Ends a session: its refresh tokens and access tokens stop working. */
	@Transactional
	public void signOut(UUID sessionId) {
		MarketScope.require();
		sessions.findWithLockById(sessionId).ifPresent(session -> {
			revoke(session, RevocationReason.SIGNED_OUT, clock.instant());
			log.info("Session {} signed out", sessionId);
		});
	}

	/** Records a step-up verification and returns an access token that carries it. */
	@Transactional
	public IssuedAccessToken markVerified(UUID sessionId) {
		MarketScope.require();
		UserSessionEntity session = sessions.findWithLockById(sessionId)
			.filter(candidate -> candidate.isActive(clock.instant()))
			.orElseThrow(RefreshRejectedException::new);
		session.markVerified(clock.instant());
		UserAccountEntity account = accounts.findById(session.getAccountId()).orElseThrow(RefreshRejectedException::new);
		return accessTokens.issueForSession(account, session);
	}

	/**
	 * Whether the session is active and its account is not disabled, for the access-token check on
	 * every request: revoking the session or disabling the account ends its access tokens at once.
	 */
	@Transactional(readOnly = true)
	public boolean isActive(UUID sessionId) {
		MarketScope.require();
		return sessions.isUsable(sessionId, clock.instant());
	}

	private IssuedSession issue(UserAccountEntity account, UserSessionEntity session, Instant now) {
		String value = newRefreshTokenValue();
		Instant expiresAt = earliest(now.plus(settings.refreshTokenLifetime()), session.getExpiresAt());
		refreshTokens.save(new RefreshTokenEntity(Objects.requireNonNull(session.getId()), hash(value), expiresAt));
		IssuedAccessToken accessToken = accessTokens.issueForSession(account, session);
		return new IssuedSession(accessToken, value, expiresAt, Objects.requireNonNull(session.getId()),
				Objects.requireNonNull(account.getId()), account.getAccountType());
	}

	private void revoke(UserSessionEntity session, RevocationReason reason, Instant now) {
		session.revoke(reason, now);
		refreshTokens.findBySessionIdAndStatus(Objects.requireNonNull(session.getId()), RefreshTokenEntity.Status.ACTIVE)
			.forEach(RefreshTokenEntity::revoke);
	}

	private String newRefreshTokenValue() {
		byte[] bytes = new byte[REFRESH_TOKEN_BYTES];
		random.nextBytes(bytes);
		return REFRESH_TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/** SHA-256, hex. A refresh token has 256 random bits, so an unkeyed hash is enough to protect it at rest. */
	static String hash(String refreshToken) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private static Instant earliest(Instant first, Instant second) {
		return first.isBefore(second) ? first : second;
	}

}
