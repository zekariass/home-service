package com.homeservice.api.communications.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's follow-up tasks. */
public interface FollowUpTaskRepository extends JpaRepository<FollowUpTaskEntity, UUID> {

	/** The task a staff user created with this Idempotency-Key. */
	Optional<FollowUpTaskEntity> findByCreatedByAndIdempotencyKey(UUID createdBy, String idempotencyKey);

	/** The tasks created with these contacts. */
	List<FollowUpTaskEntity> findBySourceContactIdIn(Collection<UUID> contactIds);

	/** Every task of a record (its timeline). */
	List<FollowUpTaskEntity> findByRecordTypeAndRecordId(String recordType, UUID recordId);

}
