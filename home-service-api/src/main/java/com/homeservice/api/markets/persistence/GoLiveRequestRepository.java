package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Go-live requests of the current market. */
public interface GoLiveRequestRepository extends JpaRepository<GoLiveRequestEntity, UUID> {

	Optional<GoLiveRequestEntity> findByStatus(GoLiveRequestEntity.Status status);

	List<GoLiveRequestEntity> findAllByOrderByRequestedAtDescIdDesc();

}
