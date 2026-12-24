package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Market-scoped like its entity: every query sees only the current market's files. */
interface StoredFileRepository extends JpaRepository<StoredFileEntity, UUID> {

	/**
	 * The current market's files whose object must be deleted: past their retention date,
	 * presigned uploads never completed, and deletions left unfinished. Files whose last purge
	 * attempt failed are skipped until their next attempt is due, so they can't block the rest.
	 * Unfinished deletions come first, since their object may already be gone while the row still
	 * says otherwise; then the oldest retention date.
	 */
	@Query("""
			select f from StoredFileEntity f
			where f.deletedAt is null
			  and (f.nextPurgeAttemptAt is null or f.nextPurgeAttemptAt <= :now)
			  and (f.retentionUntil <= :now
			       or f.status = :deleting
			       or (f.status = :pending and f.createdAt <= :abandonedBefore))
			order by case when f.status = :deleting then 0 else 1 end, f.retentionUntil, f.id
			""")
	List<StoredFileEntity> findDueForDeletion(Instant now, Instant abandonedBefore, FileStatus pending,
			FileStatus deleting, Limit limit);

}
