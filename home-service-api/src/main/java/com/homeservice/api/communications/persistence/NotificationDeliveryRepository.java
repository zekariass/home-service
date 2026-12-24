package com.homeservice.api.communications.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's delivery log. */
public interface NotificationDeliveryRepository extends JpaRepository<NotificationDeliveryEntity, UUID> {

	/** The deliveries of a notification, with their templates, in channel order. */
	@EntityGraph(attributePaths = "template")
	List<NotificationDeliveryEntity> findByNotificationIdOrderByChannel(UUID notificationId);

	/** A delivery with its notification and template, for sending it. */
	@EntityGraph(attributePaths = { "notification", "template" })
	Optional<NotificationDeliveryEntity> findWithNotificationById(UUID id);

}
