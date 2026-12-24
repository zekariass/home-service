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
 *     events.publishEvent(new OfferAccepted(UUID.randomUUID(), id.value()));
 * }
 * }</pre>
 * Spring Modulith's event publication registry writes one row per event and listener to
 * {@code event_publication} in that same transaction. Listeners run only after it commits; a
 * rolled-back transaction leaves no row and no delivery; a crash after commit leaves an incomplete
 * row that is delivered again (on restart, and by the periodic resubmission of failed
 * publications).
 * <p>
 * <b>Listening.</b> Another module listens with {@code @ApplicationModuleListener} (asynchronous,
 * after commit, in its own transaction). The publication is marked complete in that transaction,
 * so a listener that throws is retried later. Because delivery is at least once, every listener
 * with side effects wraps them in {@link com.homeservice.api.shared.events.ProcessedEvents}:
 * <pre>{@code
 * @ApplicationModuleListener
 * void on(OfferAccepted event) {
 *     processedEvents.processOnce("communications.offer-accepted-sms", event, () -> sendSms(event));
 * }
 * }</pre>
 * Events carry IDs, not personal data or whole aggregates: they are stored as JSON.
 */
@NamedInterface("events")
@NullMarked
package com.homeservice.api.shared.events;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
