package com.homeservice.api.communications.delivery;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryContext;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryEvent;
import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Every status change of a delivery: the transition table decides, the entity stores the target
 * state, and the status history records it, in the caller's transaction (AGENTS.md section 6,
 * "State machines, history and audit"). The entity is optimistically locked, so two concurrent
 * changes cannot both commit.
 */
@Component
public class DeliveryTransitions {

	/** The status-history source of sending. */
	public static final String SOURCE = "notification-dispatch";

	/** The actor of sending. */
	public static final Actor DISPATCHER = Actor.system(SOURCE);

	private final StatusHistory history;

	private final Clock clock;

	public DeliveryTransitions(StatusHistory history, Clock clock) {
		this.history = history;
		this.clock = clock;
	}

	/** Records the initial {@code PENDING} status of a delivery just saved. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void created(NotificationDeliveryEntity delivery) {
		history.recordTransition(StatusChange.created(DeliveryStatusTable.RECORD_TYPE,
				Objects.requireNonNull(delivery.getId(), "id"), MarketScope.require(), delivery.getStatus(), "QUEUED",
				DISPATCHER, SOURCE, null, clock.instant()));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void accepted(NotificationDeliveryEntity delivery, @Nullable String providerMessageId) {
		Instant now = clock.instant();
		TransitionResult<DeliveryStatus, DeliveryEvent> result = apply(delivery, DeliveryEvent.SEND_ACCEPTED,
				DISPATCHER, SOURCE, null, now);
		delivery.recordSent(result.to(), providerMessageId, now);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void retrying(NotificationDeliveryEntity delivery, String reason, Instant nextAttemptAt) {
		TransitionResult<DeliveryStatus, DeliveryEvent> result = apply(delivery, DeliveryEvent.SEND_FAILED_TEMPORARILY,
				DISPATCHER, SOURCE, reason, clock.instant());
		delivery.recordRetrying(result.to(), reason, nextAttemptAt);
	}

	/**
	 * Gives the delivery up.
	 * @param event {@code SEND_FAILED_PERMANENTLY}, {@code RETRIES_EXHAUSTED} or
	 *     {@code OUTCOME_UNKNOWN}
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void failed(NotificationDeliveryEntity delivery, DeliveryEvent event, String reason) {
		Instant now = clock.instant();
		TransitionResult<DeliveryStatus, DeliveryEvent> result = apply(delivery, event, DISPATCHER, SOURCE, reason, now);
		delivery.recordFailed(result.to(), reason, now);
	}

	/** The provider's delivery receipt: delivered. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void deliveryConfirmed(NotificationDeliveryEntity delivery, Actor provider, Instant deliveredAt) {
		TransitionResult<DeliveryStatus, DeliveryEvent> result = apply(delivery, DeliveryEvent.DELIVERY_CONFIRMED,
				provider, "provider-receipt", null, deliveredAt);
		delivery.recordDelivered(result.to(), deliveredAt);
	}

	/** The provider's delivery receipt: undeliverable. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void deliveryFailed(NotificationDeliveryEntity delivery, Actor provider, String reason, Instant failedAt) {
		TransitionResult<DeliveryStatus, DeliveryEvent> result = apply(delivery, DeliveryEvent.DELIVERY_FAILED,
				provider, "provider-receipt", reason, failedAt);
		delivery.recordFailed(result.to(), reason, failedAt);
	}

	/**
	 * Applies the table and records the history; the caller stores {@code result.to()} on the
	 * entity. Package-private so the generated table tests can drive every row with any actor.
	 */
	TransitionResult<DeliveryStatus, DeliveryEvent> apply(NotificationDeliveryEntity delivery,
			DeliveryEvent event, Actor actor, String source, @Nullable String reason, Instant occurredAt) {
		TransitionResult<DeliveryStatus, DeliveryEvent> result = DeliveryStatusTable.TABLE.apply(delivery.getStatus(),
				event, actor, DeliveryContext.NONE);
		history.recordTransition(StatusChange.of(DeliveryStatusTable.RECORD_TYPE,
				Objects.requireNonNull(delivery.getId(), "id"), MarketScope.require(), result, source, reason, occurredAt));
		return result;
	}

}
