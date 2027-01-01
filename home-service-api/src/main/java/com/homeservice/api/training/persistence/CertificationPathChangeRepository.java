package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.training.CertificationPathChangeStatus;

public interface CertificationPathChangeRepository extends JpaRepository<CertificationPathChangeEntity, UUID> {

	/** The market's changes in the status, oldest first. */
	List<CertificationPathChangeEntity> findByStatusOrderByProposedAtAscIdAsc(CertificationPathChangeStatus status);

	boolean existsBySkillCodeAndStatus(String skillCode, CertificationPathChangeStatus status);

	/** The skill of a change, read without loading the change (so a later locked read is fresh). */
	@Query("select c.skillCode from CertificationPathChangeEntity c where c.id = :id")
	Optional<String> findSkillCodeById(@Param("id") UUID id);

	/** The change, locked for the transaction. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from CertificationPathChangeEntity c where c.id = :id")
	Optional<CertificationPathChangeEntity> findForUpdate(@Param("id") UUID id);

}
