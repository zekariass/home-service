package com.homeservice.api.shared.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PricedTestItemRepository extends JpaRepository<PricedTestItem, UUID> {

	boolean existsByReference(String reference);

}
