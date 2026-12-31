package com.homeservice.api.training.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TrainingSettingsRepository extends JpaRepository<TrainingSettingsEntity, UUID> {

	/** The current market's settings (one row per market). */
	@Query("select s from TrainingSettingsEntity s")
	Optional<TrainingSettingsEntity> findCurrent();

}
