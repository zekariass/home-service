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
	 * The current market's files whose object must be deleted: past their retention date, or
	 * presigned uploads never completed. Oldest retention date first.
	 */
	@Query("""
			select f from StoredFileEntity f
			where f.deletedAt is null
			  and (f.retentionUntil <= :now or (f.status = :pending and f.createdAt <= :abandonedBefore))
			order by f.retentionUntil, f.id
			""")
	List<StoredFileEntity> findDueForDeletion(Instant now, Instant abandonedBefore, FileStatus pending, Limit limit);

}
