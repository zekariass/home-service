package com.homeservice.api.communications;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A new version of a template, for {@link NotificationTemplateService#publish}.
 *
 * @param notificationType the notification type, as in {@link NotificationRequest#notificationType()}
 * @param channel the channel
 * @param languageCode BCP 47 tag of the text, one of the platform's languages
 * @param subject ICU MessageFormat subject line; required for email, unused for SMS
 * @param body ICU MessageFormat body
 * @param needsReview {@code true} for AI-written text until a native speaker has checked it
 * @param effectiveFrom when the version takes effect; later dispatches use it from then on
 */
public record NewNotificationTemplate(String notificationType, NotificationChannel channel, String languageCode,
		@Nullable String subject, String body, boolean needsReview, Instant effectiveFrom) {

	public NewNotificationTemplate {
		Objects.requireNonNull(notificationType, "notificationType");
		Objects.requireNonNull(channel, "channel");
		Objects.requireNonNull(languageCode, "languageCode");
		Objects.requireNonNull(body, "body");
		Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

}
