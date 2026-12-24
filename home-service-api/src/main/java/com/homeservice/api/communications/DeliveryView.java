package com.homeservice.api.communications;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One entry of the delivery log: a notification on one channel. It holds no address and, once the
 * delivery is sent or has failed, no text.
 *
 * @param id the delivery's ID, also the idempotency key given to the provider
 * @param channel the channel
 * @param status where it is
 * @param templateId the exact template version that was rendered
 * @param templateVersion that template's version number
 * @param languageCode the template's language
 * @param attempts attempts started so far
 * @param failureReason a short code, for example {@code no-address} or {@code outcome-unknown}, when
 *     the last attempt failed
 * @param sentAt when the provider accepted it
 * @param deliveredAt when the provider confirmed delivery
 * @param failedAt when it was given up
 */
public record DeliveryView(UUID id, NotificationChannel channel, DeliveryStatus status, UUID templateId,
		int templateVersion, String languageCode, int attempts, @Nullable String failureReason,
		@Nullable Instant sentAt, @Nullable Instant deliveredAt, @Nullable Instant failedAt) {

}
