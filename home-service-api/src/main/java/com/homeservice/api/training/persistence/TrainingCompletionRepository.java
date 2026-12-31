package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.training.TrainingCompletionStatus;

public interface TrainingCompletionRepository extends JpaRepository<TrainingCompletionEntity, UUID> {

	Optional<TrainingCompletionEntity> findByProviderIdAndModuleIdAndStatus(UUID providerId, UUID moduleId,
			TrainingCompletionStatus status);

	List<TrainingCompletionEntity> findByProviderIdAndStatus(UUID providerId, TrainingCompletionStatus status);

}
