package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's address fields. */
public interface AddressFieldRepository extends JpaRepository<AddressFieldEntity, UUID> {

	@EntityGraph(attributePaths = "labels")
	List<AddressFieldEntity> findAllByOrderBySortOrder();

}
