package com.homeservice.api.communications;

import java.util.List;
import java.util.UUID;

/**
 * A customer's channel preferences in the current market, one entry per channel in channel order.
 *
 * @param customerId the customer
 * @param channels the setting of every channel
 */
public record NotificationPreferencesView(UUID customerId, List<ChannelPreferenceView> channels) {

	public NotificationPreferencesView {
		channels = List.copyOf(channels);
	}

}
