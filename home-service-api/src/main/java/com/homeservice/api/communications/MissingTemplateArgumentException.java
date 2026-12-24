package com.homeservice.api.communications;

import java.util.Set;

/**
 * A template uses placeholders the request gave no value for. A programming error of the caller:
 * the message is not sent with a raw {@code {placeholder}} in it.
 */
public class MissingTemplateArgumentException extends IllegalArgumentException {

	public MissingTemplateArgumentException(String notificationType, NotificationChannel channel,
			Set<String> missing) {
		super("Notification type " + notificationType + " on " + channel + " needs values for " + missing);
	}

}
