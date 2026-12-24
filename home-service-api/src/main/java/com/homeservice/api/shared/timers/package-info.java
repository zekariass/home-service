/**
 * Durable, cluster-safe timers for business deadlines (Design §15.8, §8.3): offer and hold
 * expiry, provider response windows, SLA escalations, payment reminders and grace periods.
 * In-memory {@code @Scheduled} methods are never used for these.
 * <p>
 * <b>Scheduling.</b> Call {@link com.homeservice.api.shared.timers.Timers#schedule} inside the
 * transaction that changes the record, so the timer exists if and only if the change commits:
 * <pre>{@code
 * timers.schedule(TimerRequest.of(TimerTarget.of("booking.offer", offer.id()), "booking.offer.expire",
 *         offer.expiresAt()).withIdempotencyKey("booking.offer.expire:" + offer.id()));
 * }</pre>
 * The timer belongs to the current market, which is required: {@code Timers} finds, lists,
 * reschedules and cancels only that market's timers, and throws {@code MarketScopeRequiredException}
 * outside a market scope. Platform housekeeping that belongs to no market uses
 * {@link com.homeservice.api.shared.timers.Timers#platformWide()} explicitly.
 * <p>
 * The idempotency key names one logical deadline. Scheduling it again returns the existing timer
 * in its current status (it may have fired or been cancelled) and throws
 * {@link com.homeservice.api.shared.timers.TimerKeyConflictException} if the target, action, due
 * time or market differ. The due time is compared exactly, so take it from stored data (the
 * offer's expiry), never from a recomputed {@code clock.instant()}. Cancel with
 * {@link com.homeservice.api.shared.timers.Timers#cancel(java.util.UUID)} or by target and action,
 * for example when the invoice is paid; move a scheduled, cancelled or dead timer to a new time
 * with {@link com.homeservice.api.shared.timers.Timers#reschedule}, for example when the payment is
 * reversed. A fired timer is done: a new deadline gets a new key.
 * <p>
 * <b>Handling.</b> Register a {@link com.homeservice.api.shared.timers.TimerHandler} bean per
 * action. The handler runs in the timer's market (entered before the handler's transaction
 * starts, as AGENTS.md section 6 requires; none for a platform-wide timer), inside the transaction
 * that marks the timer fired, so its database changes and the "fired" mark commit together,
 * exactly once, even with several API instances. If it throws, everything it did is rolled back
 * and the timer is retried with backoff, then marked {@code DEAD} after the configured number of
 * attempts. A handler must therefore:
 * <ul>
 * <li>re-check the target record's state (the offer may already be accepted);</li>
 * <li>keep external side effects (SMS, gateway calls) out of the handler: publish a domain event
 * instead, and do the side effect in an idempotent event listener;</li>
 * <li>finish well within {@code homeservice.timers.execution-timeout}. That timeout is only
 * checked when a statement runs, so it cannot cut short a slow outside call; such a call holds the
 * row lock and a connection, and blocks a concurrent cancel or reschedule, for as long as it takes
 * (see {@link com.homeservice.api.shared.timers.TimerHandler}).</li>
 * </ul>
 * Timers are stored in {@code shared_timer}, so Admin can list them by record. The
 * {@code homeservice.timers.dead} and {@code homeservice.timers.lag} gauges report dead timers and
 * how overdue the oldest due timer is.
 */
@NamedInterface("timers")
@NullMarked
package com.homeservice.api.shared.timers;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
