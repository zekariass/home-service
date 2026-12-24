/**
 * Domain events between modules, through a transactional outbox, and idempotent consumers
 * (Design §15.8, §15.2).
 * <p>
 * <b>Publishing.</b> A module defines its events as records in its published API, each
 * implementing {@link com.homeservice.api.shared.events.MarketEvent} (it happened in a market:
 * nearly every event) or {@link com.homeservice.api.shared.events.PlatformEvent} (it belongs to no
 * market); {@link com.homeservice.api.shared.events.DomainEvent} is sealed to these two. It
 * publishes them with Spring's {@code ApplicationEventPublisher} inside the transaction that
 * changes its state:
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
 * {@link com.homeservice.api.shared.events.MarketEvent#marketId() market}, entered before that
 * transaction starts, so its JPA queries are scoped as usual; a platform event's listener runs
 * without a market, and a listener on anything that is not a {@code DomainEvent} fails. The
 * publication is marked complete in that transaction, so a listener that throws is retried later. Because delivery is at least once, every listener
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
 * Events carry IDs, not personal data or whole aggregates: they are stored as JSON. The
 * {@code homeservice.events.failed} and {@code homeservice.events.abandoned} gauges report the
 * resubmission backlog and the publications that gave up.
 */
@NamedInterface("events")
@NullMarked
package com.homeservice.api.shared.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
