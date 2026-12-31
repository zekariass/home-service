package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.training.TrainingModuleStatus;

public interface TrainingModuleRepository extends JpaRepository<TrainingModuleEntity, UUID> {

	Optional<TrainingModuleEntity> findByCode(String code);

	List<TrainingModuleEntity> findAllByOrderByCodeAsc();

	List<TrainingModuleEntity> findByStatusOrderByCodeAsc(TrainingModuleStatus status);

	/** The module, locked for the transaction (its changes are serialised). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select m from TrainingModuleEntity m where m.id = :id")
	Optional<TrainingModuleEntity> findForUpdate(@Param("id") UUID id);

}
