package com.homeservice.api.communications.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Customers' channel choices in the current market. */
public interface CustomerNotificationPreferenceRepository
		extends JpaRepository<CustomerNotificationPreferenceEntity, UUID> {

	List<CustomerNotificationPreferenceEntity> findByCustomerId(UUID customerId);

}
