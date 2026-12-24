package com.homeservice.api.scheduling.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Agreements of the current market (scoped by Hibernate, like every market-scoped repository). */
public interface AgreementRepository extends JpaRepository<AgreementEntity, UUID> {

	boolean existsByReference(String reference);

	@EntityGraph(attributePaths = "policies")
	Optional<AgreementEntity> findByOfferId(UUID offerId);

	@EntityGraph(attributePaths = "policies")
	Optional<AgreementEntity> findWithPoliciesById(UUID id);

}
