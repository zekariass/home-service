package com.homeservice.api.support.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The access log, scoped to the current market. Inserts only. */
public interface SensitiveDetailsAccessRepository extends JpaRepository<SensitiveDetailsAccessEntity, UUID> {

	/** Entries from {@code from} (inclusive) to {@code to} (exclusive), newest first, with optional filters. */
	@Query("""
			select a from SensitiveDetailsAccessEntity a
			where a.occurredAt >= :from and a.occurredAt < :to
			    and (:customerId is null or a.customerId = :customerId)
			    and (:accessorId is null or a.accessorId = :accessorId)
			    and (:recordType is null or a.recordType = :recordType)
			    and (:recordId is null or a.recordId = :recordId)
			    and (:purpose is null or a.purpose = :purpose)
			    and (:outcome is null or a.outcome = :outcome)
			order by a.occurredAt desc, a.id desc""")
	List<SensitiveDetailsAccessEntity> findPage(@Param("from") Instant from, @Param("to") Instant to,
			@Param("customerId") @Nullable UUID customerId, @Param("accessorId") @Nullable UUID accessorId,
			@Param("recordType") @Nullable String recordType, @Param("recordId") @Nullable UUID recordId,
			@Param("purpose") @Nullable String purpose, @Param("outcome") @Nullable String outcome, Pageable page);

}
