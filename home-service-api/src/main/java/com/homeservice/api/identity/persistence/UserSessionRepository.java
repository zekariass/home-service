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

	/** Whether the session is active and unexpired at {@code now}, and its account is active. */
	@Query("""
			select case when count(s) > 0 then true else false end
			from UserSessionEntity s, UserAccountEntity a
			where s.id = :id and s.status = :sessionStatus and s.expiresAt > :now
			and a.id = s.accountId and a.status = :accountStatus""")
	boolean existsUsable(UUID id, Instant now, UserSessionEntity.Status sessionStatus,
			UserAccountEntity.Status accountStatus);

	default boolean isUsable(UUID id, Instant now) {
		return existsUsable(id, now, UserSessionEntity.Status.ACTIVE, UserAccountEntity.Status.ACTIVE);
	}

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from UserSessionEntity s where s.id = :id")
	Optional<UserSessionEntity> findWithLockById(UUID id);

	/** The account's sessions on the device in that status, locked (sessions before their tokens). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select s from UserSessionEntity s
			where s.accountId = :accountId and s.deviceId = :deviceId and s.status = :status""")
	List<UserSessionEntity> findWithLockByAccountIdAndDeviceIdAndStatus(UUID accountId, String deviceId,
			UserSessionEntity.Status status);

}
