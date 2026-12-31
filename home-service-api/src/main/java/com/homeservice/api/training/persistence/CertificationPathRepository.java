package com.homeservice.api.training.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CertificationPathRepository extends JpaRepository<CertificationPathEntity, UUID> {

	Optional<CertificationPathEntity> findBySkillCode(String skillCode);

	List<CertificationPathEntity> findAllByOrderBySkillCodeAsc();

	/** The skill's path, locked for the transaction. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from CertificationPathEntity p where p.skillCode = :skillCode")
	Optional<CertificationPathEntity> findForUpdate(@Param("skillCode") String skillCode);

}
