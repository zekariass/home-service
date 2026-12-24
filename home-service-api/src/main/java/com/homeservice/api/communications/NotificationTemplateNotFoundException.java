package com.homeservice.api.communications;

import java.util.Set;

/**
 * A notification cannot be dispatched because the current market has no template in effect for it:
 * none on any channel in the recipient's language or the fallback language, or none in those
 * languages on a channel the minimum-channel policy requires for a critical notice. Nothing is
 * saved, so the same event dispatched again once the template exists is sent. This is a configuration error, not a client error. Thrown inside the caller's
 * transaction, it rolls the dispatch back, so a listener that dispatches is retried (and shows up
 * in the failed-events gauge) until the template exists.
 */
public class NotificationTemplateNotFoundException extends RuntimeException {

	public NotificationTemplateNotFoundException(String notificationType) {
		super("No template in effect for notification type " + notificationType + " in the current market");
	}

	public NotificationTemplateNotFoundException(String notificationType, Set<NotificationChannel> channels,
			String languageCode, String fallbackLanguage) {
		super("Notification type " + notificationType + " is critical, but the current market has no template in"
				+ " effect in " + languageCode + " or " + fallbackLanguage + " on its minimum channels " + channels);
	}

}
