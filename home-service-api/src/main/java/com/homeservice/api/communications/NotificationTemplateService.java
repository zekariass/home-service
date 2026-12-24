package com.homeservice.api.communications;

import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateRepository;
import com.homeservice.api.communications.template.TemplateRenderer;
import com.homeservice.api.markets.MarketService;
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

	/** The foreign key from a template's market and language to the market's languages. */
	private static final String LANGUAGE_OFFERED = "notification_templates_language_offered";

	private final NotificationTemplateRepository templates;

	private final MarketService markets;

	private final Clock clock;

	NotificationTemplateService(NotificationTemplateRepository templates, MarketService markets, Clock clock) {
		this.templates = templates;
		this.markets = markets;
		this.clock = clock;
	}

	/**
	 * Publishes the next version of a template in the current market.
	 * <p>
	 * Two publications of the same template at the same moment are serialised by a unique
	 * constraint: the second one's transaction fails.
	 *
	 * The language is stored as its language subtag ({@code am-ET} as {@code am}) and must be one
	 * the market offers.
	 *
	 * @throws InvalidNotificationTemplateException if the text is not valid ICU MessageFormat or uses
	 *     {@code date}, {@code time}, {@code choice} or numbered arguments (see
	 *     {@code TemplateRenderer.argumentNames}), an email template has no subject, the type is
	 *     malformed, or the market does not offer the language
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
		String language = language(template.languageCode());
		@Nullable String subject = (template.channel() == NotificationChannel.SMS) ? null : template.subject();
		requireValid("subject", subject);
		requireValid("body", template.body());
		int next = templates
			.findLatestVersion(template.notificationType(), template.channel(), language)
			.orElse(0) + 1;
		NotificationTemplateEntity saved;
		try {
			saved = templates.saveAndFlush(new NotificationTemplateEntity(template.notificationType(),
					template.channel(), language, next, subject, template.body(), template.needsReview(),
					template.effectiveFrom()));
		}
		catch (DataIntegrityViolationException violation) {
			// A market that is not active is not checked above; its foreign key still is.
			if (violates(violation, LANGUAGE_OFFERED)) {
				throw new InvalidNotificationTemplateException("The market does not offer the language " + language,
						violation);
			}
			throw violation;
		}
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

	private String language(String tag) {
		String language;
		try {
			language = LanguageCodes.normalise(tag);
		}
		catch (IllegalArgumentException invalid) {
			throw new InvalidNotificationTemplateException("Not a language tag: " + tag, invalid);
		}
		if (MarketLanguages.of(markets, MarketScope.require()).filter(offered -> !offered.contains(language)).isPresent()) {
			throw new InvalidNotificationTemplateException("The market does not offer the language " + language);
		}
		return language;
	}

	/** Whether the violation is of this constraint, by name. */
	private static boolean violates(DataIntegrityViolationException violation, String constraint) {
		for (Throwable cause = violation; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException hibernate && hibernate.getConstraintName() != null
					&& hibernate.getConstraintName().equalsIgnoreCase(constraint)) {
				return true;
			}
			if (cause instanceof SQLException sql && sql.getMessage() != null && sql.getMessage().contains(constraint)) {
				return true;
			}
		}
		return false;
	}

	private static void requireValid(String part, @Nullable String pattern) {
		if (pattern == null) {
			return;
		}
		try {
			TemplateRenderer.argumentNames(pattern);
		}
		catch (IllegalArgumentException invalid) {
			throw new InvalidNotificationTemplateException("The " + part + " is not a valid template: " + invalid.getMessage(),
					invalid);
		}
	}

}
