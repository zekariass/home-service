package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Market Pack evidence of the current market. */
public interface PackEvidenceRepository extends JpaRepository<PackEvidenceEntity, UUID> {

	Optional<PackEvidenceEntity> findByItem(String item);

	List<PackEvidenceEntity> findAllByOrderByItem();

}
