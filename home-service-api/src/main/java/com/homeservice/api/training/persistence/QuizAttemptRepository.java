package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.training.QuizAttemptStatus;

public interface QuizAttemptRepository extends JpaRepository<QuizAttemptEntity, UUID> {

	/** The provider's attempts of the module, newest first. */
	List<QuizAttemptEntity> findByProviderIdAndModuleIdOrderByIssuedAtDesc(UUID providerId, UUID moduleId);

	List<QuizAttemptEntity> findByProviderIdOrderByIssuedAtDesc(UUID providerId);

	/** The module's SUBMITTED attempts, for the sign-off queue. */
	List<QuizAttemptEntity> findByModuleIdAndStatus(UUID moduleId, QuizAttemptStatus status);

	Optional<QuizAttemptEntity> findByProviderIdAndModuleIdAndStatus(UUID providerId, UUID moduleId,
			QuizAttemptStatus status);

	/** The provider of an attempt, read without loading the attempt (so a later locked read is fresh). */
	@Query("select a.providerId from QuizAttemptEntity a where a.id = :id")
	Optional<UUID> findProviderIdById(@Param("id") UUID id);

	/** The attempt, locked for the transaction, so two submissions of it are handled one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from QuizAttemptEntity a where a.id = :id")
	Optional<QuizAttemptEntity> findForUpdate(@Param("id") UUID id);

}
