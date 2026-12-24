package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One notification on one channel: the dispatch record of the delivery log. Market-scoped and
 * optimistically locked.
 * <p>
 * The status is changed only through the {@code communications.delivery} transition table: the
 * {@code record...} mutators take the table's target state. The rendered subject and body are kept
 * only while the delivery may still be sent, and erased when it is sent or has failed.
 */
@Entity
@Table(name = "notification_deliveries")
public class NotificationDeliveryEntity extends MarketScopedEntity {

	private static final int MAX_REASON_LENGTH = 100;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "notification_id", nullable = false, updatable = false)
	private @Nullable NotificationEntity notification;

	@Enumerated(EnumType.STRING)
	@Column(name = "channel", nullable = false, length = 20, updatable = false)
	private @Nullable NotificationChannel channel;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "template_id", nullable = false, updatable = false)
	private @Nullable NotificationTemplateEntity template;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private DeliveryStatus status;

	@Column(name = "subject")
	private @Nullable String subject;

	@Column(name = "body")
	private @Nullable String body;

	@Column(name = "attempts", nullable = false)
	private int attempts;

	@Column(name = "claimed_until")
	private @Nullable Instant claimedUntil;

	@Column(name = "next_attempt_at")
	private @Nullable Instant nextAttemptAt;

	@Column(name = "provider_message_id", length = 200)
	private @Nullable String providerMessageId;

	@Column(name = "failure_reason", length = MAX_REASON_LENGTH)
	private @Nullable String failureReason;

	@Column(name = "sent_at")
	private @Nullable Instant sentAt;

	@Column(name = "delivered_at")
	private @Nullable Instant deliveredAt;

	@Column(name = "failed_at")
	private @Nullable Instant failedAt;

	/** For JPA. */
	protected NotificationDeliveryEntity() {
		this.status = DeliveryStatus.PENDING;
	}

	/** A new delivery, {@code PENDING}, with the text rendered from {@code template}. */
	public NotificationDeliveryEntity(NotificationEntity notification, NotificationChannel channel,
			NotificationTemplateEntity template, @Nullable String subject, String body) {
		this.notification = Objects.requireNonNull(notification, "notification");
		this.channel = Objects.requireNonNull(channel, "channel");
		this.template = Objects.requireNonNull(template, "template");
		this.status = DeliveryStatus.PENDING;
		this.subject = subject;
		this.body = Objects.requireNonNull(body, "body");
	}

	/**
	 * Claims the next attempt until {@code leaseEnd}: the attempt counter goes up, and the claim is
	 * committed before the adapter is called.
	 */
	public void claim(Instant leaseEnd) {
		requireSendable();
		this.attempts++;
		this.claimedUntil = Objects.requireNonNull(leaseEnd, "leaseEnd");
	}

	/** The provider accepted the message. */
	public void recordSent(DeliveryStatus to, @Nullable String providerMessageId, Instant at) {
		this.status = to;
		this.providerMessageId = truncate(providerMessageId, 200);
		this.sentAt = at;
		this.failureReason = null;
		this.nextAttemptAt = null;
		this.claimedUntil = null;
		eraseContent();
	}

	/** A temporary failure: the next attempt is due at {@code nextAttemptAt}. */
	public void recordRetrying(DeliveryStatus to, String reason, Instant nextAttemptAt) {
		this.status = to;
		this.failureReason = truncate(reason, MAX_REASON_LENGTH);
		this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
		this.claimedUntil = null;
	}

	/** Given up. */
	public void recordFailed(DeliveryStatus to, String reason, Instant at) {
		this.status = to;
		this.failureReason = truncate(reason, MAX_REASON_LENGTH);
		this.failedAt = at;
		this.nextAttemptAt = null;
		this.claimedUntil = null;
		eraseContent();
	}

	/** The provider confirmed delivery. */
	public void recordDelivered(DeliveryStatus to, Instant at) {
		this.status = to;
		this.deliveredAt = at;
	}

	private void requireSendable() {
		if (status != DeliveryStatus.PENDING && status != DeliveryStatus.RETRYING) {
			throw new IllegalStateException("Delivery " + getId() + " is " + status + " and cannot be sent");
		}
	}

	private void eraseContent() {
		this.subject = null;
		this.body = null;
	}

	private static @Nullable String truncate(@Nullable String value, int length) {
		return (value == null || value.length() <= length) ? value : value.substring(0, length);
	}

	public NotificationEntity getNotification() {
		return Objects.requireNonNull(notification, "notification");
	}

	public NotificationChannel getChannel() {
		return Objects.requireNonNull(channel, "channel");
	}

	public NotificationTemplateEntity getTemplate() {
		return Objects.requireNonNull(template, "template");
	}

	public DeliveryStatus getStatus() {
		return status;
	}

	public @Nullable String getSubject() {
		return subject;
	}

	public @Nullable String getBody() {
		return body;
	}

	public int getAttempts() {
		return attempts;
	}

	public @Nullable Instant getClaimedUntil() {
		return claimedUntil;
	}

	public @Nullable Instant getNextAttemptAt() {
		return nextAttemptAt;
	}

	public @Nullable String getProviderMessageId() {
		return providerMessageId;
	}

	public @Nullable String getFailureReason() {
		return failureReason;
	}

	public @Nullable Instant getSentAt() {
		return sentAt;
	}

	public @Nullable Instant getDeliveredAt() {
		return deliveredAt;
	}

	public @Nullable Instant getFailedAt() {
		return failedAt;
	}

}
