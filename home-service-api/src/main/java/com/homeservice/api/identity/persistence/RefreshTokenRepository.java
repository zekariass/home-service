package com.homeservice.api.identity.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Refresh tokens of the current market. */
public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, UUID> {

	/** The token with this hash, locked, so two refreshes with one token run one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from RefreshTokenEntity t where t.tokenHash = :tokenHash")
	Optional<RefreshTokenEntity> findWithLockByTokenHash(String tokenHash);

	/**
	 * The session of a token, read without a lock: callers lock the session first and then the
	 * token, the one lock order of every session operation.
	 */
	@Query("select t.sessionId from RefreshTokenEntity t where t.tokenHash = :tokenHash")
	Optional<UUID> findSessionIdByTokenHash(String tokenHash);

	List<RefreshTokenEntity> findBySessionIdAndStatus(UUID sessionId, RefreshTokenEntity.Status status);

}
