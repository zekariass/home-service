package com.homeservice.api.communications;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One version of a template: a notification type's text on one channel, in one language, in the
 * current market.
 *
 * @param id the template version's ID
 * @param notificationType the notification type
 * @param channel the channel
 * @param languageCode BCP 47 tag of the text
 * @param templateVersion 1, 2, 3 and so on (not the optimistic-lock version)
 * @param subject ICU MessageFormat subject line: the email subject, push title or inbox title; none
 *     for SMS
 * @param body ICU MessageFormat body
 * @param needsReview whether the text is AI-written and not yet checked by a native speaker
 * @param effectiveFrom when this version took or takes effect
 */
public record NotificationTemplateView(UUID id, String notificationType, NotificationChannel channel,
		String languageCode, int templateVersion, @Nullable String subject, String body, boolean needsReview,
		Instant effectiveFrom) {

}
