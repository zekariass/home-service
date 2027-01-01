package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The current market's contact log. */
public interface ContactRepository extends JpaRepository<ContactEntity, UUID> {

	/** The contact a staff user logged with this Idempotency-Key. */
	Optional<ContactEntity> findByRecordedByAndIdempotencyKey(UUID recordedBy, String idempotencyKey);

	/** Every contact of a record (its timeline). */
	List<ContactEntity> findByRecordTypeAndRecordId(String recordType, UUID recordId);

	/** The first page of a record's contacts, newest first. */
	@Query("""
			select c from ContactEntity c where c.recordType = :recordType and c.recordId = :recordId
			order by c.occurredAt desc, c.id desc""")
	List<ContactEntity> firstPage(String recordType, UUID recordId, Limit limit);

	/** The contacts after a position (older, or as old with a lower ID), newest first. */
	@Query("""
			select c from ContactEntity c where c.recordType = :recordType and c.recordId = :recordId
			and (c.occurredAt < :occurredAt or (c.occurredAt = :occurredAt and c.id < :id))
			order by c.occurredAt desc, c.id desc""")
	List<ContactEntity> pageAfter(String recordType, UUID recordId, Instant occurredAt, UUID id, Limit limit);

}
