package com.homeservice.api.communications.delivery;

import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * Runs a delivery's retry timer. It only checks that the delivery is still waiting for this retry
 * and publishes {@link DeliveryRetryDue}; the outside call is made by {@link DeliveryListener}, so
 * the timer's row lock is never held during it (P0.10's guide).
 */
@Component
class DeliveryRetryTimerHandler implements TimerHandler {

	private final NotificationDeliveryRepository deliveries;

	private final ApplicationEventPublisher events;

	DeliveryRetryTimerHandler(NotificationDeliveryRepository deliveries, ApplicationEventPublisher events) {
		this.deliveries = deliveries;
		this.events = events;
	}

	@Override
	public String action() {
		return DeliveryAttempts.RETRY_ACTION;
	}

	@Override
	public void handle(Timer timer) {
		String attempt = timer.payload().get(DeliveryAttempts.ATTEMPT_PAYLOAD);
		deliveries.findById(timer.target().id())
			.filter(delivery -> delivery.getStatus() == DeliveryStatus.RETRYING)
			.filter(delivery -> Integer.toString(delivery.getAttempts()).equals(attempt))
			.ifPresent(delivery -> events.publishEvent(new DeliveryRetryDue(UuidV7.next(), MarketScope.require(),
					Objects.requireNonNull(delivery.getId(), "id"))));
	}

}
