/**
 * Domain events between modules, through a transactional outbox, and idempotent consumers
 * (Design §15.8, §15.2).
 * <p>
 * <b>Publishing.</b> A module defines its events as records implementing
 * {@link com.homeservice.api.shared.events.DomainEvent} in its published API, and publishes them
 * with Spring's {@code ApplicationEventPublisher} inside the transaction that changes its state:
 * <pre>{@code
 * @Transactional
 * public void accept(OfferId id) {
 *     // ... change state ...
 *     events.publishEvent(new OfferAccepted(UuidV7.next(), MarketScope.require(), id.value()));
 * }
 * }</pre>
 * Spring Modulith's event publication registry writes one row per event and listener to
 * {@code event_publication} in that same transaction. Listeners run only after it commits; a
 * rolled-back transaction leaves no row and no delivery. A crash after commit leaves an incomplete
 * row: the staleness monitor marks it failed, and housekeeping resubmits failed publications with
 * backoff until the listener succeeds or the attempts run out (status {@code ABANDONED}).
 * <p>
 * <b>Listening.</b> Another module listens with {@code @ApplicationModuleListener} (asynchronous,
 * after commit, in its own transaction). The listener runs in the event's
 * {@link com.homeservice.api.shared.events.DomainEvent#marketId() market}, entered before that
 * transaction starts, so its JPA queries are scoped as usual. The publication is marked complete in that transaction,
 * so a listener that throws is retried later. Because delivery is at least once, every listener
 * records its work through {@link com.homeservice.api.shared.events.ProcessedEvents}:
 * <pre>{@code
 * @ApplicationModuleListener
 * void on(OfferAccepted event) {
 *     processedEvents.processOnce("communications.offer-accepted-sms", event,
 *             () -> deliveries.queueSms(event.offerId(), event.eventId()));
 * }
 * }</pre>
 * That makes the listener's <em>database</em> effects happen once. A call to an outside system
 * (SMS, gateway) is not covered by the transaction: make it with the event ID as the provider's
 * idempotency key, or after committing a dispatch record (see {@code ProcessedEvents}).
 * <p>
 * Events carry IDs, not personal data or whole aggregates: they are stored as JSON.
 */
@NamedInterface("events")
@NullMarked
package com.homeservice.api.shared.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
