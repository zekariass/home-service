package com.homeservice.api.communications;

/**
 * A customer's setting for one channel.
 *
 * @param channel the channel
 * @param enabled whether ordinary notices are sent on it
 * @param optOutAllowed whether the customer may turn it off ({@code false} for the in-app inbox)
 * @param criticalNoticesStillSent whether critical notices (security, payment failure, visit
 *     cancellation, Design §11) are sent on it even when it is off, under the minimum-channel policy
 */
public record ChannelPreferenceView(NotificationChannel channel, boolean enabled, boolean optOutAllowed,
		boolean criticalNoticesStillSent) {

}
