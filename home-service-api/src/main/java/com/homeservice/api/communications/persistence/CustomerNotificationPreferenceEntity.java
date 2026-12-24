package com.homeservice.api.communications.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A customer's choice for one channel in one market. No row means the configured default. The in-app
 * inbox has no row: it is always on.
 */
@Entity
@Table(name = "customer_notification_preferences")
public class CustomerNotificationPreferenceEntity extends MarketScopedEntity {

	@Column(name = "customer_id", nullable = false, updatable = false)
	private @Nullable UUID customerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "channel", nullable = false, length = 20, updatable = false)
	private @Nullable NotificationChannel channel;

	@Column(name = "enabled", nullable = false)
	private boolean enabled;

	/** For JPA. */
	protected CustomerNotificationPreferenceEntity() {
	}

	public CustomerNotificationPreferenceEntity(UUID customerId, NotificationChannel channel, boolean enabled) {
		if (channel == NotificationChannel.IN_APP) {
			throw new IllegalArgumentException("The in-app inbox is always on and has no preference");
		}
		this.customerId = Objects.requireNonNull(customerId, "customerId");
		this.channel = Objects.requireNonNull(channel, "channel");
		this.enabled = enabled;
	}

	/** Turns the channel on or off. */
	public void choose(boolean enabled) {
		this.enabled = enabled;
	}

	public UUID getCustomerId() {
		return Objects.requireNonNull(customerId, "customerId");
	}

	public NotificationChannel getChannel() {
		return Objects.requireNonNull(channel, "channel");
	}

	public boolean isEnabled() {
		return enabled;
	}

}
