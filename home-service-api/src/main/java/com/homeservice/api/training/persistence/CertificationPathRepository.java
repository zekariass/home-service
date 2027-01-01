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

	/**
	 * Every path of the market with a share lock for the transaction (award evaluation): an approved
	 * path change, which holds its path's row, is seen whole or not at all. An entity already loaded
	 * in the transaction is returned as loaded: refresh it after the lock.
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select p from CertificationPathEntity p order by p.skillCode")
	List<CertificationPathEntity> findAllForShare();

	/** The skill's path, locked for the transaction. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from CertificationPathEntity p where p.skillCode = :skillCode")
	Optional<CertificationPathEntity> findForUpdate(@Param("skillCode") String skillCode);

}
