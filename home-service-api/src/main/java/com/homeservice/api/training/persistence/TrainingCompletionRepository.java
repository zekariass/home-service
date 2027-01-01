package com.homeservice.api.training.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.training.TrainingCompletionStatus;

public interface TrainingCompletionRepository extends JpaRepository<TrainingCompletionEntity, UUID> {

	Optional<TrainingCompletionEntity> findByProviderIdAndModuleIdAndStatus(UUID providerId, UUID moduleId,
			TrainingCompletionStatus status);

	List<TrainingCompletionEntity> findByProviderIdAndStatus(UUID providerId, TrainingCompletionStatus status);

	List<TrainingCompletionEntity> findByProviderIdOrderByCompletedAtDescIdDesc(UUID providerId);

	Optional<TrainingCompletionEntity> findByAttemptIdAndStatus(UUID attemptId, TrainingCompletionStatus status);

	Optional<TrainingCompletionEntity> findBySignOffIdAndStatus(UUID signOffId, TrainingCompletionStatus status);

	/** The providers with a COMPLETED completion of one of the modules, in ID order. */
	@Query("""
			select distinct c.providerId from TrainingCompletionEntity c
			where c.moduleId in :moduleIds and c.status = com.homeservice.api.training.TrainingCompletionStatus.COMPLETED
			order by c.providerId
			""")
	List<UUID> findProvidersWithCompletionOf(@Param("moduleIds") Collection<UUID> moduleIds);

}
