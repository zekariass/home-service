package com.homeservice.api.shared.events;

import java.util.UUID;

/**
 * Idempotent consumers: records which consumer has processed which event, so a redelivered event's
 * side effects run once (Design §15.8).
 * <p>
 * Call it inside the consumer's transaction (an {@code @ApplicationModuleListener} has one). The
 * record is written in that transaction, so it commits together with the side effects' database
 * changes: if they roll back, so does the record, and the redelivery runs them again. Two
 * deliveries of one event at the same moment are serialised by the database; the second one
 * waits for the first and then skips.
 */
public interface ProcessedEvents {

	/**
	 * Runs {@code sideEffects} unless {@code consumer} has already processed {@code eventId}, and
	 * records it as processed.
	 *
	 * @param consumer a stable name for the consuming listener, for example
	 *     {@code communications.offer-accepted-sms}; renaming it makes old events look new
	 * @return {@code true} if the side effects ran, {@code false} if this was a redelivery
	 * @throws org.springframework.transaction.IllegalTransactionStateException if there is no
	 *     transaction
	 */
	boolean processOnce(String consumer, UUID eventId, Runnable sideEffects);

	/** {@link #processOnce(String, UUID, Runnable)} with the event's own ID. */
	default boolean processOnce(String consumer, DomainEvent event, Runnable sideEffects) {
		return processOnce(consumer, event.eventId(), sideEffects);
	}

	/** Whether {@code consumer} has processed {@code eventId}. */
	boolean isProcessed(String consumer, UUID eventId);

}
