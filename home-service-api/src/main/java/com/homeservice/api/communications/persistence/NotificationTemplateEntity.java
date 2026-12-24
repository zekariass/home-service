package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One version of a template: a notification type's text on one channel, in one language. Market-
 * scoped. A published text is never changed, so the entity has no mutators: a change is a new
 * {@code templateVersion}. Hibernate never updates it ({@link Immutable}), and database triggers
 * reject UPDATE and DELETE.
 */
@Entity
@Immutable
@Table(name = "notification_templates")
public class NotificationTemplateEntity extends MarketScopedEntity {

	@Column(name = "notification_type", nullable = false, length = 100, updatable = false)
	private String notificationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "channel", nullable = false, length = 20, updatable = false)
	private @Nullable NotificationChannel channel;

	@Column(name = "language_code", nullable = false, length = 35, updatable = false)
	private String languageCode;

	/** 1, 2, 3 and so on (not the optimistic-lock version). */
	@Column(name = "template_version", nullable = false, updatable = false)
	private int templateVersion;

	@Column(name = "subject", updatable = false)
	private @Nullable String subject;

	@Column(name = "body", nullable = false, updatable = false)
	private String body;

	@Column(name = "needs_review", nullable = false, updatable = false)
	private boolean needsReview;

	@Column(name = "effective_from", nullable = false, updatable = false)
	private @Nullable Instant effectiveFrom;

	/** For JPA. */
	protected NotificationTemplateEntity() {
		this.notificationType = "";
		this.languageCode = "";
		this.body = "";
	}

	public NotificationTemplateEntity(String notificationType, NotificationChannel channel, String languageCode,
			int templateVersion, @Nullable String subject, String body, boolean needsReview, Instant effectiveFrom) {
		if (templateVersion < 1) {
			throw new IllegalArgumentException("Template versions start at 1");
		}
		this.notificationType = Objects.requireNonNull(notificationType, "notificationType");
		this.channel = Objects.requireNonNull(channel, "channel");
		this.languageCode = Objects.requireNonNull(languageCode, "languageCode");
		this.templateVersion = templateVersion;
		this.subject = subject;
		this.body = Objects.requireNonNull(body, "body");
		this.needsReview = needsReview;
		this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

	public String getNotificationType() {
		return notificationType;
	}

	public NotificationChannel getChannel() {
		return Objects.requireNonNull(channel, "channel");
	}

	public String getLanguageCode() {
		return languageCode;
	}

	public int getTemplateVersion() {
		return templateVersion;
	}

	public @Nullable String getSubject() {
		return subject;
	}

	public String getBody() {
		return body;
	}

	public boolean isNeedsReview() {
		return needsReview;
	}

	public Instant getEffectiveFrom() {
		return Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

}
