/**
 * Webhook inbox (Design §15.8, §10.10, §15.5): inbound gateway and messaging webhooks are stored
 * as received (the body as decoded text, with sensitive fields redacted; not byte-exact, see
 * {@link com.homeservice.api.shared.inbox.InboundWebhook#payload()}), acknowledged at once, and
 * processed asynchronously, so a slow handler never makes the sender retry or give up.
 * <p>
 * <b>Receiving.</b> A webhook controller (added with each gateway adapter, P0.28) first checks the
 * request is genuine and fresh: it verifies the signature over the raw body with the source's
 * signing secret, and rejects a request whose signed timestamp is outside a small tolerance, so a
 * captured request cannot be replayed later. The inbox does neither; it trusts what it is given.
 * The controller then calls {@link com.homeservice.api.shared.inbox.WebhookInbox#store} with the
 * source, the sender's own per-event ID (not a payment or transaction reference), the headers worth
 * keeping, the raw body and the webhook's market, and answers 2xx as soon as it returns. The market
 * is required: the controller resolves it from the endpoint or the credentials that verified the
 * request, because the handler runs inside a transaction and can no longer enter one. Reading
 * messages back ({@code WebhookInbox.find}) sees only the current market's messages. It does no other work. A
 * redelivered webhook (same source and event ID) is stored once and reported as a duplicate; one
 * whose body differs is also flagged and logged. The controller still answers 2xx.
 * <p>
 * <b>Redacting.</b> Credential headers ({@code Authorization}, {@code Cookie} and similar) are
 * never stored. For anything else sensitive in a source's payload or headers, register a
 * {@link com.homeservice.api.shared.inbox.WebhookRedactor} bean for that source; it runs before
 * the webhook is stored.
 * <p>
 * <b>Processing.</b> Register one {@link com.homeservice.api.shared.inbox.WebhookHandler} bean per
 * source. It runs in the message's market (entered before its transaction starts), inside the
 * transaction that marks the message processed, so its database changes commit exactly once; if
 * it throws, they roll back and the message is retried with backoff, then marked {@code DEAD}
 * after the configured number of attempts. Handlers must tolerate events arriving out of order
 * and late. The {@code homeservice.inbox.dead} and {@code homeservice.inbox.lag} gauges report
 * dead messages and how overdue the oldest waiting one is.
 */
@NamedInterface("inbox")
@NullMarked
package com.homeservice.api.shared.inbox;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
