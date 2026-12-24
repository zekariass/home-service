package com.homeservice.api.communications;

import java.util.Set;

/**
 * A notification cannot be dispatched because the current market has no template in effect for it:
 * none on any channel, or none on a channel the minimum-channel policy requires for a critical
 * notice. This is a configuration error, not a client error. Thrown inside the caller's
 * transaction, it rolls the dispatch back, so a listener that dispatches is retried (and shows up
 * in the failed-events gauge) until the template exists.
 */
public class NotificationTemplateNotFoundException extends RuntimeException {

	public NotificationTemplateNotFoundException(String notificationType) {
		super("No template in effect for notification type " + notificationType + " in the current market");
	}

	public NotificationTemplateNotFoundException(String notificationType, Set<NotificationChannel> channels) {
		super("Notification type " + notificationType + " is critical, but the current market has no template in"
				+ " effect on its minimum channels " + channels);
	}

}
