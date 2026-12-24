package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface StoredFileRepository extends JpaRepository<StoredFileEntity, UUID> {

	/** Market-scoped lookup: a file of another market is never found. */
	Optional<StoredFileEntity> findByIdAndMarketId(UUID id, UUID marketId);

	/**
	 * Files whose object must be deleted: past their retention date, or presigned uploads never
	 * completed. Oldest retention date first. Not market-scoped: retention is a system job across
	 * markets.
	 */
	@Query("""
			select f from StoredFileEntity f
			where f.deletedAt is null
			  and (f.retentionUntil <= :now or (f.status = :pending and f.createdAt <= :abandonedBefore))
			order by f.retentionUntil, f.id
			""")
	List<StoredFileEntity> findDueForDeletion(Instant now, Instant abandonedBefore, FileStatus pending, Limit limit);

}
