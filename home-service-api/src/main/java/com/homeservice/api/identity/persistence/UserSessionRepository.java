package com.homeservice.api.identity.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Sessions of the current market. */
public interface UserSessionRepository extends JpaRepository<UserSessionEntity, UUID> {

	boolean existsByIdAndStatusAndExpiresAtAfter(UUID id, UserSessionEntity.Status status, Instant now);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from UserSessionEntity s where s.id = :id")
	Optional<UserSessionEntity> findWithLockById(UUID id);

	List<UserSessionEntity> findByAccountIdAndDeviceIdAndStatus(UUID accountId, String deviceId,
			UserSessionEntity.Status status);

}
