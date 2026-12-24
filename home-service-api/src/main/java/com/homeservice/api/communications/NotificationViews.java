package com.homeservice.api.communications;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateEntity;

/** Maps entities to the published view records. Entities never leave the module. */
final class NotificationViews {

	private NotificationViews() {
	}

	static NotificationView of(NotificationEntity notification, List<NotificationDeliveryEntity> deliveries) {
		return new NotificationView(Objects.requireNonNull(notification.getId(), "id"), notification.getSourceEventId(),
				notification.getNotificationType(),
				new Recipient(notification.getRecipientType(), notification.getRecipientId()), notification.isCritical(),
				notification.getLanguageCode(), Objects.requireNonNull(notification.getCreatedAt(), "createdAt"),
				deliveries.stream()
					.sorted(Comparator.comparing(NotificationDeliveryEntity::getChannel))
					.map(NotificationViews::of)
					.toList());
	}

	static DeliveryView of(NotificationDeliveryEntity delivery) {
		NotificationTemplateEntity template = delivery.getTemplate();
		return new DeliveryView(Objects.requireNonNull(delivery.getId(), "id"), delivery.getChannel(),
				delivery.getStatus(), Objects.requireNonNull(template.getId(), "templateId"), template.getTemplateVersion(),
				template.getLanguageCode(), delivery.getAttempts(), delivery.getFailureReason(), delivery.getSentAt(),
				delivery.getDeliveredAt(), delivery.getFailedAt());
	}

	static NotificationTemplateView of(NotificationTemplateEntity template) {
		return new NotificationTemplateView(Objects.requireNonNull(template.getId(), "id"),
				template.getNotificationType(), template.getChannel(), template.getLanguageCode(),
				template.getTemplateVersion(), template.getSubject(), template.getBody(), template.isNeedsReview(),
				template.getEffectiveFrom());
	}

}
