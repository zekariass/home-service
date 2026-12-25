package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentFileRepository extends JpaRepository<DocumentFileEntity, UUID> {

	/** In upload order. */
	List<DocumentFileEntity> findByDocumentIdOrderByCreatedAtAscIdAsc(UUID documentId);

	List<DocumentFileEntity> findByDocumentIdInOrderByCreatedAtAscIdAsc(Collection<UUID> documentIds);

}
