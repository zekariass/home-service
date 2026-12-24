package com.homeservice.api.communications.delivery;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A notification's deliveries were committed {@code PENDING} and can be sent. Published by dispatch
 * in its transaction, so it is delivered only if they were committed. Internal to the module.
 *
 * @param eventId this event's ID
 * @param marketId the notification's market
 * @param notificationId the notification
 */
public record NotificationQueued(UUID eventId, UUID marketId, UUID notificationId) implements MarketEvent {

}
