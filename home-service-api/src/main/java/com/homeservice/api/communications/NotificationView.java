package com.homeservice.api.communications;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A dispatched notification and its deliveries, one per channel it was sent on.
 *
 * @param id the notification's ID
 * @param sourceEventId the event it is about
 * @param notificationType what the notice is
 * @param recipient who it is for
 * @param critical whether the minimum-channel policy for critical notices applied
 * @param languageCode the language asked for (or the fallback language)
 * @param createdAt when it was dispatched
 * @param deliveries the delivery log, in channel order
 */
public record NotificationView(UUID id, UUID sourceEventId, String notificationType, Recipient recipient,
		boolean critical, String languageCode, Instant createdAt, List<DeliveryView> deliveries) {

	public NotificationView {
		deliveries = List.copyOf(deliveries);
	}

}
