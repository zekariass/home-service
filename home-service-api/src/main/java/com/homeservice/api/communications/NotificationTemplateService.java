package com.homeservice.api.communications;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateRepository;
import com.homeservice.api.communications.template.TemplateRenderer;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: the current market's notification templates, per notification type, channel and
 * language, versioned (Design §11). A published version is never changed; publishing again adds
 * the next version, and dispatches from its {@code effectiveFrom} on use it. Deliveries keep the
 * exact version they were rendered from.
 * <p>
 * The Admin screens that edit templates come later; P0.20's configuration versioning framework
 * (not merged yet) is expected to take over the versioning, as a follow-up.
 */
@Service
public class NotificationTemplateService {

	private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9]*([-.][a-z0-9]+)*");

	private final NotificationTemplateRepository templates;

	private final Clock clock;

	NotificationTemplateService(NotificationTemplateRepository templates, Clock clock) {
		this.templates = templates;
		this.clock = clock;
	}

	/**
	 * Publishes the next version of a template in the current market.
	 * <p>
	 * Two publications of the same template at the same moment are serialised by a unique
	 * constraint: the second one's transaction fails.
	 *
	 * @throws InvalidNotificationTemplateException if the text is not valid ICU MessageFormat, an
	 *     email template has no subject, or the type is malformed
	 */
	@Transactional
	public NotificationTemplateView publish(NewNotificationTemplate template) {
		MarketScope.require();
		if (template.notificationType().length() > 100 || !TYPE.matcher(template.notificationType()).matches()) {
			throw new InvalidNotificationTemplateException(
					"Notification types are lower case with dots or hyphens: " + template.notificationType());
		}
		if (template.channel() == NotificationChannel.EMAIL && template.subject() == null) {
			throw new InvalidNotificationTemplateException("An email template needs a subject");
		}
		@Nullable String subject = (template.channel() == NotificationChannel.SMS) ? null : template.subject();
		requireValid("subject", subject);
		requireValid("body", template.body());
		int next = templates
			.findLatestVersion(template.notificationType(), template.channel(), template.languageCode())
			.orElse(0) + 1;
		NotificationTemplateEntity saved = templates.saveAndFlush(new NotificationTemplateEntity(
				template.notificationType(), template.channel(), template.languageCode(), next, subject, template.body(),
				template.needsReview(), template.effectiveFrom()));
		return NotificationViews.of(saved);
	}

	/** The version of a template in effect now, in exactly this language. */
	@Transactional(readOnly = true)
	public Optional<NotificationTemplateView> findCurrent(String notificationType, NotificationChannel channel,
			String languageCode) {
		MarketScope.require();
		return templates.findCurrent(notificationType, channel, languageCode, clock.instant())
			.map(NotificationViews::of);
	}

	/** Every version of a type's templates, by channel, language and version. */
	@Transactional(readOnly = true)
	public List<NotificationTemplateView> findVersions(String notificationType) {
		MarketScope.require();
		return templates.findByNotificationTypeOrderByChannelAscLanguageCodeAscTemplateVersionAsc(notificationType)
			.stream()
			.map(NotificationViews::of)
			.toList();
	}

	private static void requireValid(String part, @Nullable String pattern) {
		if (pattern == null) {
			return;
		}
		try {
			TemplateRenderer.argumentNames(pattern);
		}
		catch (IllegalArgumentException invalid) {
			throw new InvalidNotificationTemplateException("The " + part + " is not valid ICU MessageFormat", invalid);
		}
	}

}
