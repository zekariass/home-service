package com.homeservice.api.training.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingModuleVersionRepository extends JpaRepository<TrainingModuleVersionEntity, UUID> {

	Optional<TrainingModuleVersionEntity> findByModuleIdAndVersionNumber(UUID moduleId, int versionNumber);

	/** Newest first. */
	List<TrainingModuleVersionEntity> findByModuleIdOrderByVersionNumberDesc(UUID moduleId);

	/** The current version of each of these modules (none for a module never published). */
	@Query("""
			select v from TrainingModuleVersionEntity v, TrainingModuleEntity m
			where m.id in :moduleIds and v.moduleId = m.id and v.versionNumber = m.currentVersion
			""")
	List<TrainingModuleVersionEntity> findCurrentVersions(@Param("moduleIds") Collection<UUID> moduleIds);

}
