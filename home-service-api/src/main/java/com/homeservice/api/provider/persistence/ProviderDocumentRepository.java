package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentStatus;

public interface ProviderDocumentRepository extends JpaRepository<ProviderDocumentEntity, UUID> {

	/** Newest first. */
	List<ProviderDocumentEntity> findByProviderIdOrderByIdDesc(UUID providerId);

	List<ProviderDocumentEntity> findByProviderIdAndStatusIn(UUID providerId,
			Collection<ProviderDocumentStatus> statuses);

	Optional<ProviderDocumentEntity> findByProviderIdAndKindAndStatus(UUID providerId, ProviderDocumentKind kind,
			ProviderDocumentStatus status);

	List<ProviderDocumentEntity> findByIdIn(Collection<UUID> ids);

}
