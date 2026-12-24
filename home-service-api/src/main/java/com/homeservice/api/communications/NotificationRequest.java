package com.homeservice.api.communications;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * A notification to send: one notification type to one recipient, because of one event.
 *
 * @param sourceEventId the ID of the event the notification is about, usually the domain event's
 *     {@code eventId()}. With the type and the recipient it is the idempotency key: dispatching the
 *     same three again sends nothing new (Design §11). A reminder that is meant to be sent again
 *     (a second reminder) has its own event, for example its timer's ID.
 * @param notificationType what the notice is, lower case with dots or hyphens, prefixed with the
 *     sending module, for example {@code scheduling.visit-cancelled}. Templates are looked up by it,
 *     and the policy decides by it whether the notice is critical.
 * @param recipient who it is for
 * @param languageCode the recipient's language (BCP 47, for example {@code am}), if the caller knows
 *     it; otherwise the configured fallback language is used. Only the language subtag counts:
 *     {@code am-ET} is stored as {@code am}. A language the market does not offer, and a channel
 *     without a template in the language, fall back to the fallback language.
 * @param arguments values for the templates' placeholders, by placeholder name. Pass codes,
 *     references and phone-number-like values as {@link TemplateArgument#text text}: a
 *     {@link TemplateArgument#number number} is formatted for the language, with digit grouping
 *     ({@code 12,345}).
 */
public record NotificationRequest(UUID sourceEventId, String notificationType, Recipient recipient,
		@Nullable String languageCode, Map<String, TemplateArgument> arguments) {

	private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9]*([-.][a-z0-9]+)*");

	public NotificationRequest {
		Objects.requireNonNull(sourceEventId, "sourceEventId");
		Objects.requireNonNull(notificationType, "notificationType");
		if (notificationType.length() > 100 || !TYPE.matcher(notificationType).matches()) {
			throw new IllegalArgumentException(
					"notificationType must be lower case with dots or hyphens, at most 100 characters, for example"
							+ " 'scheduling.visit-cancelled': " + notificationType);
		}
		Objects.requireNonNull(recipient, "recipient");
		if (languageCode != null) {
			if (languageCode.isBlank()) {
				throw new IllegalArgumentException("languageCode must not be blank when given");
			}
			languageCode = LanguageCodes.normalise(languageCode);
		}
		arguments = Map.copyOf(arguments);
	}

	/** A request without a language and without arguments. */
	public static NotificationRequest of(UUID sourceEventId, String notificationType, Recipient recipient) {
		return new NotificationRequest(sourceEventId, notificationType, recipient, null, Map.of());
	}

	public NotificationRequest inLanguage(String languageCode) {
		return new NotificationRequest(sourceEventId, notificationType, recipient, languageCode, arguments);
	}

	public NotificationRequest withArgument(String name, TemplateArgument value) {
		Map<String, TemplateArgument> more = new LinkedHashMap<>(arguments);
		more.put(name, value);
		return new NotificationRequest(sourceEventId, notificationType, recipient, languageCode, more);
	}

	/** Hides the argument values, which may be personal data. */
	@Override
	public String toString() {
		return "NotificationRequest[sourceEventId=" + sourceEventId + ", notificationType=" + notificationType
				+ ", recipient=" + recipient + ", languageCode=" + languageCode + ", arguments=" + arguments.keySet()
				+ "]";
	}

}
