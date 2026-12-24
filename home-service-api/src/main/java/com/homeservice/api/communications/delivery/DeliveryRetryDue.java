package com.homeservice.api.communications.delivery;

import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A retrying delivery's next attempt is due. Published by the retry timer's handler, so the outside
 * call is made by a listener, not inside the timer's lock. Internal to the module.
 *
 * @param eventId this event's ID
 * @param marketId the delivery's market
 * @param deliveryId the delivery
 */
public record DeliveryRetryDue(UUID eventId, UUID marketId, UUID deliveryId) implements MarketEvent {

}
