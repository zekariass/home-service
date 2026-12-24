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
 * <p>
 * <b>"Once" covers database effects only.</b> Work inside {@code sideEffects} that writes to this
 * database commits exactly once with the record. A call to an outside system (SMS, push, email,
 * a gateway) does not: if the call succeeds and the transaction then fails to commit (a crash, a
 * timeout, a later error), the record is rolled back and the redelivery makes the call again.
 * "Never a second SMS" (Design §15.8) therefore needs one of these as well:
 * <ul>
 * <li>pass the event ID, or a key derived from it, as the provider's idempotency key, so the
 * provider drops the repeat; or</li>
 * <li>commit a dispatch record (for example "SMS for event X: sending") in its own transaction
 * <em>before</em> the call, and on redelivery look at it instead of calling blindly; a call whose
 * outcome is unknown is retried only where the provider deduplicates, otherwise it is left for a
 * person to check. The notifications delivery log (P0.14) is built this way.</li>
 * </ul>
 * The usual shape: the listener only records the work in the database inside
 * {@code processOnce}, and a separate step makes the outside call with the idempotency key.
 */
public interface ProcessedEvents {

	/**
	 * Runs {@code sideEffects} unless {@code consumer} has already processed {@code eventId}, and
	 * records it as processed, in the caller's transaction. Exactly once for database effects; see
	 * the type's documentation for calls to outside systems.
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
