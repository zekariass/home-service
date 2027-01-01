package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LessonViewRepository extends JpaRepository<LessonViewEntity, UUID> {

	/** In the order they first arrived. */
	List<LessonViewEntity> findByProviderIdAndModuleIdOrderByReceivedAtAscLessonIdAsc(UUID providerId, UUID moduleId);

	List<LessonViewEntity> findByProviderIdOrderByReceivedAtAscLessonIdAsc(UUID providerId);

	/** Every lesson view of the module, for the sign-off queue. */
	List<LessonViewEntity> findByModuleId(UUID moduleId);

}
