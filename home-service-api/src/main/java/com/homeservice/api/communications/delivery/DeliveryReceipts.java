package com.homeservice.api.communications.delivery;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Applies providers' delivery receipts to the delivery log, for the webhook handlers of the real
 * adapters (P1.G2). Receipts may arrive twice, late or out of order: one for a delivery that is not
 * {@code SENT} any more (or not in this market) is ignored.
 */
@Component
public class DeliveryReceipts {

	private final NotificationDeliveryRepository deliveries;

	private final DeliveryTransitions transitions;

	DeliveryReceipts(NotificationDeliveryRepository deliveries, DeliveryTransitions transitions) {
		this.deliveries = deliveries;
		this.transitions = transitions;
	}

	/**
	 * The provider delivered the message.
	 * @return whether the receipt changed the delivery
	 */
	@Transactional
	public boolean delivered(UUID deliveryId, Actor provider, Instant deliveredAt) {
		MarketScope.require();
		return deliveries.findById(deliveryId).filter(delivery -> delivery.getStatus() == DeliveryStatus.SENT).map(delivery -> {
			transitions.deliveryConfirmed(delivery, provider, deliveredAt);
			return true;
		}).orElse(false);
	}

	/**
	 * The provider could not deliver the message.
	 * @param reason a short code from the provider, never message text
	 * @return whether the receipt changed the delivery
	 */
	@Transactional
	public boolean undeliverable(UUID deliveryId, Actor provider, String reason, Instant failedAt) {
		MarketScope.require();
		return deliveries.findById(deliveryId).filter(delivery -> delivery.getStatus() == DeliveryStatus.SENT).map(delivery -> {
			transitions.deliveryFailed(delivery, provider, reason, failedAt);
			return true;
		}).orElse(false);
	}

}
