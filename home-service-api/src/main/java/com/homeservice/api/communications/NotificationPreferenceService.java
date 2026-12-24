package com.homeservice.api.communications;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceEntity;
import com.homeservice.api.communications.persistence.CustomerNotificationPreferenceRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: customers' channel preferences in the current market (Design §11: "Customers
 * choose their channel preferences. Critical notices ... follow a defined minimum channel policy").
 * <p>
 * A customer turns SMS, push and email on or off. The in-app inbox is always on. A critical notice
 * is still sent on the minimum channels when the customer has turned them off; the view says which
 * channels those are, so the app can tell the customer.
 */
@Service
public class NotificationPreferenceService {

	private final CustomerNotificationPreferenceRepository preferences;

	private final ChannelPolicy policy;

	NotificationPreferenceService(CustomerNotificationPreferenceRepository preferences, ChannelPolicy policy) {
		this.preferences = preferences;
		this.policy = policy;
	}

	/** The customer's preferences, every channel, with defaults where the customer has not chosen. */
	@Transactional(readOnly = true)
	public NotificationPreferencesView get(UUID customerId) {
		MarketScope.require();
		return view(customerId);
	}

	/**
	 * Turns channels on or off. Channels not in {@code choices} keep their setting.
	 *
	 * @throws ChannelOptOutNotAllowedException if {@code choices} turns the in-app inbox off
	 */
	@Transactional
	public NotificationPreferencesView update(UUID customerId, Map<NotificationChannel, Boolean> choices) {
		MarketScope.require();
		if (Boolean.FALSE.equals(choices.get(NotificationChannel.IN_APP))) {
			throw new ChannelOptOutNotAllowedException(NotificationChannel.IN_APP);
		}
		List<CustomerNotificationPreferenceEntity> stored = preferences.findByCustomerId(customerId);
		choices.forEach((channel, enabled) -> {
			if (channel == NotificationChannel.IN_APP) {
				return;
			}
			stored.stream()
				.filter(preference -> preference.getChannel() == channel)
				.findFirst()
				.ifPresentOrElse(preference -> preference.choose(enabled),
						() -> preferences.save(new CustomerNotificationPreferenceEntity(customerId, channel, enabled)));
		});
		preferences.flush();
		return view(customerId);
	}

	private NotificationPreferencesView view(UUID customerId) {
		Map<NotificationChannel, Boolean> enabled = policy.enabledChannels(customerId);
		Set<NotificationChannel> minimum = policy.minimumChannels();
		List<ChannelPreferenceView> channels = new ArrayList<>();
		for (NotificationChannel channel : NotificationChannel.values()) {
			channels.add(new ChannelPreferenceView(channel, enabled.get(channel), channel != NotificationChannel.IN_APP,
					minimum.contains(channel)));
		}
		return new NotificationPreferencesView(customerId, channels);
	}

}
