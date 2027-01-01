package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PracticalSignOffRepository extends JpaRepository<PracticalSignOffEntity, UUID> {

	/** The provider's sign-offs, newest first. */
	List<PracticalSignOffEntity> findByProviderIdOrderByRecordedAtDescIdDesc(UUID providerId);

	/** Every sign-off of the module, for the sign-off queue. */
	List<PracticalSignOffEntity> findByModuleId(UUID moduleId);

	/** The sign-off, locked for the transaction, so two voidings of it are handled one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from PracticalSignOffEntity s where s.id = :id")
	Optional<PracticalSignOffEntity> findForUpdate(@Param("id") UUID id);

}
