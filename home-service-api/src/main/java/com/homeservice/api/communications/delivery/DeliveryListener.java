package com.homeservice.api.communications.delivery;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationDeliveryRepository;

/**
 * Sends deliveries after their dispatch has committed ({@link NotificationQueued}), and again when a
 * retry is due ({@link DeliveryRetryDue}). Runs in the event's market.
 * <p>
 * Delivery is at least once, and that is safe: each delivery's own record (its status and claim,
 * see {@link DeliveryAttempts}) decides whether to send, so a redelivered event sends nothing new.
 * That record is the dispatch record P0.10's guide asks for; {@code ProcessedEvents} is not used
 * here, because it would only cover the database effects. If another sender holds a claim on a
 * delivery right now, the listener fails, so the event is resubmitted later and finds the outcome.
 * <p>
 * The listeners run without a transaction ({@code NOT_SUPPORTED}), so no database transaction or
 * connection is held while a channel adapter calls its provider; {@link DeliveryAttempts} opens its
 * own short transactions for the claim and for recording the outcome.
 */
@Component
class DeliveryListener {

	private final NotificationDeliveryRepository deliveries;

	private final DeliveryAttempts attempts;

	DeliveryListener(NotificationDeliveryRepository deliveries, DeliveryAttempts attempts) {
		this.deliveries = deliveries;
		this.attempts = attempts;
	}

	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(NotificationQueued event) {
		List<UUID> ids = deliveries.findByNotificationIdOrderByChannel(event.notificationId())
			.stream()
			.map(NotificationDeliveryEntity::getId)
			.map(id -> Objects.requireNonNull(id, "id"))
			.toList();
		boolean inProgress = false;
		for (UUID id : ids) {
			inProgress |= attempts.attempt(id) == DeliveryAttempts.Outcome.IN_PROGRESS;
		}
		if (inProgress) {
			throw new DeliveryInProgressException(event.notificationId());
		}
	}

	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	void on(DeliveryRetryDue event) {
		if (attempts.attempt(event.deliveryId()) == DeliveryAttempts.Outcome.IN_PROGRESS) {
			throw new DeliveryInProgressException(event.deliveryId());
		}
	}

	/** Another sender holds a claim; the event is retried later. */
	static final class DeliveryInProgressException extends IllegalStateException {

		DeliveryInProgressException(UUID id) {
			super("A delivery of " + id + " is being sent by another sender; retrying the event later");
		}

	}

}
