/**
 * Webhook inbox (Design §15.8, §10.10, §15.5): inbound gateway and messaging webhooks are stored
 * raw, acknowledged at once, and processed asynchronously, so a slow handler never makes the
 * sender retry or give up.
 * <p>
 * <b>Receiving.</b> A webhook controller (added with each gateway adapter) verifies the request's
 * signature, then calls {@link com.homeservice.api.shared.inbox.WebhookInbox#store} with the source,
 * the sender's event ID, the headers worth keeping and the raw body, and answers 2xx as soon as it
 * returns. It does no other work. A redelivered webhook (same source and event ID) is stored once
 * and reported as a duplicate; the controller still answers 2xx.
 * <p>
 * <b>Redacting.</b> Credential headers ({@code Authorization}, {@code Cookie} and similar) are
 * never stored. For anything else sensitive in a source's payload or headers, register a
 * {@link com.homeservice.api.shared.inbox.WebhookRedactor} bean for that source; it runs before
 * the webhook is stored.
 * <p>
 * <b>Processing.</b> Register one {@link com.homeservice.api.shared.inbox.WebhookHandler} bean per
 * source. It runs inside the transaction that marks the message processed, so its database
 * changes commit exactly once; if it throws, they roll back and the message is retried with
 * backoff, then marked {@code DEAD} after the configured number of attempts. Handlers must
 * tolerate events arriving out of order and late.
 */
@NamedInterface("inbox")
@NullMarked
package com.homeservice.api.shared.inbox;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
