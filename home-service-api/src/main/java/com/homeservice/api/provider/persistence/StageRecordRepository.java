package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.StageOutcome;

public interface StageRecordRepository extends JpaRepository<StageRecordEntity, UUID> {

	List<StageRecordEntity> findByProviderId(UUID providerId);

	List<StageRecordEntity> findByProviderIdIn(Collection<UUID> providerIds);

	Optional<StageRecordEntity> findByProviderIdAndStage(UUID providerId, PipelineStage stage);

	boolean existsByDocumentIdAndOutcome(UUID documentId, StageOutcome outcome);

}
