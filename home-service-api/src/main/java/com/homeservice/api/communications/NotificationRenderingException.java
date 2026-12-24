package com.homeservice.api.communications;

/**
 * A template could not be rendered with the request's values, for example text passed for a
 * {@code plural} placeholder. Deterministic: dispatching the same request again fails the same way
 * until the template or the caller is fixed, so a caller should not retry it in a loop. The
 * message names the type, channel and template version, never the values, which may be personal
 * data.
 */
public class NotificationRenderingException extends IllegalArgumentException {

	public NotificationRenderingException(String notificationType, NotificationChannel channel, int templateVersion,
			String languageCode, Class<? extends Throwable> problem) {
		super("Notification type " + notificationType + " on " + channel + ", template version " + templateVersion
				+ " in " + languageCode + ", cannot be rendered with the request's values (" + problem.getSimpleName()
				+ ")");
	}

}
