package com.homeservice.api.communications;

/**
 * The outcome of {@link NotificationService#dispatch}.
 *
 * @param notification the notification, new or the one dispatched before for the same event,
 *     type and recipient
 * @param newlyDispatched {@code false} if the same event had already been dispatched, in which case
 *     nothing new was queued or sent
 */
public record DispatchResult(NotificationView notification, boolean newlyDispatched) {

}
