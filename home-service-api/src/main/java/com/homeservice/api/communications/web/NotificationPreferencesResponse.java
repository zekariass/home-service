package com.homeservice.api.communications.web;

import java.util.List;

import com.homeservice.api.communications.ChannelPreferenceView;
import com.homeservice.api.communications.NotificationPreferencesView;

/** Contract schema {@code NotificationPreferences}. */
record NotificationPreferencesResponse(List<ChannelPreferenceResponse> channels) {

	static NotificationPreferencesResponse from(NotificationPreferencesView preferences) {
		return new NotificationPreferencesResponse(
				preferences.channels().stream().map(ChannelPreferenceResponse::from).toList());
	}

	/** Contract schema {@code ChannelPreference}. */
	record ChannelPreferenceResponse(String channel, boolean enabled, boolean optOutAllowed,
			boolean criticalNoticesStillSent) {

		static ChannelPreferenceResponse from(ChannelPreferenceView preference) {
			return new ChannelPreferenceResponse(preference.channel().name(), preference.enabled(),
					preference.optOutAllowed(), preference.criticalNoticesStillSent());
		}

	}

}
