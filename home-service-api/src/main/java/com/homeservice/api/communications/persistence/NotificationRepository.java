package com.homeservice.api.communications.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.communications.RecipientType;

/** The current market's notifications. */
public interface NotificationRepository extends JpaRepository<NotificationEntity, UUID> {

	/** The notification already dispatched for this source event, type and recipient, if any. */
	Optional<NotificationEntity> findBySourceEventIdAndNotificationTypeAndRecipientTypeAndRecipientId(
			UUID sourceEventId, String notificationType, RecipientType recipientType, UUID recipientId);

}
