package com.homeservice.api.communications.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.RecipientType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A dispatched notification: one notification type for one recipient, because of one source event.
 * That triple is unique per market, which makes dispatch idempotent. Holds no personal data: the
 * recipient is an ID and the template arguments are not stored. Never changes after insert.
 */
@Entity
@Table(name = "notifications")
public class NotificationEntity extends MarketScopedEntity {

	@Column(name = "source_event_id", nullable = false, updatable = false)
	private @Nullable UUID sourceEventId;

	@Column(name = "notification_type", nullable = false, length = 100, updatable = false)
	private String notificationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "recipient_type", nullable = false, length = 20, updatable = false)
	private @Nullable RecipientType recipientType;

	@Column(name = "recipient_id", nullable = false, updatable = false)
	private @Nullable UUID recipientId;

	@Column(name = "critical", nullable = false, updatable = false)
	private boolean critical;

	@Column(name = "language_code", nullable = false, length = 35, updatable = false)
	private String languageCode;

	/** For JPA. */
	protected NotificationEntity() {
		this.notificationType = "";
		this.languageCode = "";
	}

	public NotificationEntity(UUID sourceEventId, String notificationType, RecipientType recipientType,
			UUID recipientId, boolean critical, String languageCode) {
		this.sourceEventId = Objects.requireNonNull(sourceEventId, "sourceEventId");
		this.notificationType = Objects.requireNonNull(notificationType, "notificationType");
		this.recipientType = Objects.requireNonNull(recipientType, "recipientType");
		this.recipientId = Objects.requireNonNull(recipientId, "recipientId");
		this.critical = critical;
		this.languageCode = Objects.requireNonNull(languageCode, "languageCode");
	}

	public UUID getSourceEventId() {
		return Objects.requireNonNull(sourceEventId, "sourceEventId");
	}

	public String getNotificationType() {
		return notificationType;
	}

	public RecipientType getRecipientType() {
		return Objects.requireNonNull(recipientType, "recipientType");
	}

	public UUID getRecipientId() {
		return Objects.requireNonNull(recipientId, "recipientId");
	}

	public boolean isCritical() {
		return critical;
	}

	public String getLanguageCode() {
		return languageCode;
	}

}
