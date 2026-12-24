package com.homeservice.api.communications.delivery;

import static com.homeservice.api.communications.DeliveryStatus.DELIVERED;
import static com.homeservice.api.communications.DeliveryStatus.FAILED;
import static com.homeservice.api.communications.DeliveryStatus.PENDING;
import static com.homeservice.api.communications.DeliveryStatus.RETRYING;
import static com.homeservice.api.communications.DeliveryStatus.SENT;
import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The delivery state machine (Design §8.5, §11): how one notification on one channel moves from
 * {@code PENDING} to {@code SENT}, {@code DELIVERED} or {@code FAILED}, through {@code RETRYING}.
 * Sending is done by the platform ({@code SYSTEM}); delivery receipts come from the provider
 * ({@code GATEWAY}).
 *
 * <pre>
 * | From     | Event                   | To        |
 * |----------|-------------------------|-----------|
 * | PENDING  | SEND_ACCEPTED           | SENT      |
 * | PENDING  | SEND_FAILED_TEMPORARILY | RETRYING  |
 * | PENDING  | SEND_FAILED_PERMANENTLY | FAILED    |
 * | PENDING  | RETRIES_EXHAUSTED       | FAILED    |
 * | PENDING  | OUTCOME_UNKNOWN         | FAILED    |
 * | RETRYING | (the same five rows)    |           |
 * | SENT     | DELIVERY_CONFIRMED      | DELIVERED |
 * | SENT     | DELIVERY_FAILED         | FAILED    |
 * </pre>
 */
public final class DeliveryStatusTable {

	/** The record type in the status history. */
	public static final String RECORD_TYPE = "communications.delivery";

	/** What happened to a delivery. */
	public enum DeliveryEvent {

		/** The provider took the message. */
		SEND_ACCEPTED,

		/** The provider did not take it, and another attempt is allowed. */
		SEND_FAILED_TEMPORARILY,

		/** The provider did not take it and never will, or the recipient has no address. */
		SEND_FAILED_PERMANENTLY,

		/** The provider did not take it, and the attempts have run out. */
		RETRIES_EXHAUSTED,

		/**
		 * An attempt's outcome is unknown and the provider does not drop repeats, so it is not tried
		 * again.
		 */
		OUTCOME_UNKNOWN,

		/** The provider's receipt: delivered. */
		DELIVERY_CONFIRMED,

		/** The provider's receipt: undeliverable. */
		DELIVERY_FAILED

	}

	/** Guards read nothing: no row of this table is guarded. */
	public record DeliveryContext() {

		public static final DeliveryContext NONE = new DeliveryContext();

	}

	public static final TransitionTable<DeliveryStatus, DeliveryEvent, DeliveryContext> TABLE = build();

	private DeliveryStatusTable() {
	}

	private static TransitionTable<DeliveryStatus, DeliveryEvent, DeliveryContext> build() {
		TransitionTable.Builder<DeliveryStatus, DeliveryEvent, DeliveryContext> builder = TransitionTable
			.builder(RECORD_TYPE, DeliveryStatus.class, DeliveryEvent.class, DeliveryContext.class);
		for (DeliveryStatus from : new DeliveryStatus[] { PENDING, RETRYING }) {
			builder.transition(from, DeliveryEvent.SEND_ACCEPTED, SENT).allowedActors(SYSTEM).add()
				.transition(from, DeliveryEvent.SEND_FAILED_TEMPORARILY, RETRYING).allowedActors(SYSTEM).add()
				.transition(from, DeliveryEvent.SEND_FAILED_PERMANENTLY, FAILED).allowedActors(SYSTEM).add()
				.transition(from, DeliveryEvent.RETRIES_EXHAUSTED, FAILED).allowedActors(SYSTEM).add()
				.transition(from, DeliveryEvent.OUTCOME_UNKNOWN, FAILED).allowedActors(SYSTEM).add();
		}
		return builder.transition(SENT, DeliveryEvent.DELIVERY_CONFIRMED, DELIVERED).allowedActors(GATEWAY).add()
			.transition(SENT, DeliveryEvent.DELIVERY_FAILED, FAILED).allowedActors(GATEWAY).add()
			.build();
	}

}
