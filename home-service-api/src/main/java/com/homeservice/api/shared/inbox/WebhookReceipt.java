package com.homeservice.api.shared.inbox;

import java.util.UUID;

/**
 * What {@link WebhookInbox#store} did.
 *
 * @param messageId the stored message (the earlier one, for a duplicate)
 * @param duplicate whether the same source and event ID had been stored before
 * @param payloadMismatch for a duplicate, whether its body differs from the stored one. That is
 *     not a redelivery but a sender that reuses event IDs or a forged request: it is logged, the
 *     new body is not stored, and the controller should still answer 2xx.
 */
public record WebhookReceipt(UUID messageId, boolean duplicate, boolean payloadMismatch) {
}
