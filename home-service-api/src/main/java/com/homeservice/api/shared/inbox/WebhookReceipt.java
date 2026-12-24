package com.homeservice.api.shared.inbox;

import java.util.UUID;

/**
 * What {@link WebhookInbox#store} did.
 *
 * @param messageId the stored message (the earlier one, for a duplicate)
 * @param duplicate whether the same source and event ID had been stored before
 */
public record WebhookReceipt(UUID messageId, boolean duplicate) {
}
