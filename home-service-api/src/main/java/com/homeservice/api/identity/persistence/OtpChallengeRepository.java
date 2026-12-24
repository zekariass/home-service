package com.homeservice.api.identity.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** OTP challenges of the current market. */
public interface OtpChallengeRepository extends JpaRepository<OtpChallengeEntity, UUID> {

	/**
	 * The phone number of a challenge, without loading the entity, so the caller can lock the
	 * phone's guard before it reads the challenge's state.
	 */
	@Query("select c.phoneNumber from OtpChallengeEntity c where c.id = :id")
	Optional<String> findPhoneNumberById(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from OtpChallengeEntity c where c.id = :id")
	Optional<OtpChallengeEntity> findWithLockById(UUID id);

	Optional<OtpChallengeEntity> findFirstByPhoneNumberOrderByCreatedAtDesc(String phoneNumber);

	/** Challenges sent to the phone after {@code since}, oldest first. */
	List<OtpChallengeEntity> findByPhoneNumberAndCreatedAtAfterOrderByCreatedAt(String phoneNumber, Instant since);

	List<OtpChallengeEntity> findByPhoneNumberAndStatus(String phoneNumber, OtpChallengeEntity.Status status);

}
