package com.homeservice.api.communications;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.communications.config.CommunicationsProperties;
import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceEntity;
import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceRepository;

/**
 * Which channels a notification goes to (Design §11):
 * <ul>
 * <li>only channels its type has a template on;</li>
 * <li>the in-app inbox always ("every notification", "always available");</li>
 * <li>for a customer, the channels the customer has on (or the configured default where the
 * customer has not chosen); for a provider, every channel;</li>
 * <li>for a critical notice, also the minimum channels, whatever the customer has turned off.</li>
 * </ul>
 * Which types are critical, which channels are the minimum and which are on by default are
 * configuration ({@code home-service.communications.policy}), illustrative until the owner decides.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/issues/24): the design sets no quiet
 * hours, so nothing is held back at night; if quiet hours are wanted, they are a per-market policy
 * to add here.
 */
@Component
class ChannelPolicy {

	private final CommunicationsProperties properties;

	private final CustomerNotificationPreferenceRepository preferences;

	ChannelPolicy(CommunicationsProperties properties, CustomerNotificationPreferenceRepository preferences) {
		this.properties = properties;
		this.preferences = preferences;
	}

	boolean isCritical(String notificationType) {
		return properties.getPolicy().getCriticalNotificationTypes().contains(notificationType);
	}

	Set<NotificationChannel> minimumChannels() {
		return copy(properties.getPolicy().getCriticalMinimumChannels());
	}

	/**
	 * Whether ordinary notices go to each channel, for a customer in the current market. The in-app
	 * inbox is always on.
	 */
	Map<NotificationChannel, Boolean> enabledChannels(UUID customerId) {
		Set<NotificationChannel> defaults = properties.getPolicy().getDefaultEnabledChannels();
		Map<NotificationChannel, Boolean> enabled = new EnumMap<>(NotificationChannel.class);
		for (NotificationChannel channel : NotificationChannel.values()) {
			enabled.put(channel, channel == NotificationChannel.IN_APP || defaults.contains(channel));
		}
		for (CustomerNotificationPreferenceEntity preference : preferences.findByCustomerId(customerId)) {
			enabled.put(preference.getChannel(), preference.isEnabled());
		}
		return enabled;
	}

	/** The channels to send on, from those the type has a template on. */
	Set<NotificationChannel> select(Recipient recipient, boolean critical, Set<NotificationChannel> withTemplate) {
		Set<NotificationChannel> wanted = EnumSet.of(NotificationChannel.IN_APP);
		if (recipient.type() == RecipientType.CUSTOMER) {
			enabledChannels(recipient.id()).forEach((channel, on) -> {
				if (on) {
					wanted.add(channel);
				}
			});
		}
		else {
			wanted.addAll(EnumSet.allOf(NotificationChannel.class));
		}
		if (critical) {
			wanted.addAll(minimumChannels());
		}
		wanted.retainAll(withTemplate);
		return wanted;
	}

	private static Set<NotificationChannel> copy(Set<NotificationChannel> channels) {
		return channels.isEmpty() ? EnumSet.noneOf(NotificationChannel.class) : EnumSet.copyOf(channels);
	}

}
