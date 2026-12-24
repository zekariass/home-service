package com.homeservice.api.pricing.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Price snapshots of the current market. Only inserts and reads: snapshots never change. */
public interface PriceSnapshotRepository extends JpaRepository<PriceSnapshotEntity, UUID> {

	@EntityGraph(attributePaths = "lines")
	Optional<PriceSnapshotEntity> findWithLinesById(UUID id);

}
