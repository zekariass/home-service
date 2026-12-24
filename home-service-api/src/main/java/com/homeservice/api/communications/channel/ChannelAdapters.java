package com.homeservice.api.communications.channel;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.homeservice.api.communications.NotificationChannel;

/**
 * The active adapter of every channel, exactly one each. Built by {@link ChannelAdapterConfiguration};
 * the constructor fails when a channel has none or two.
 */
public final class ChannelAdapters {

	private final Map<NotificationChannel, ChannelAdapter> byChannel;

	public ChannelAdapters(List<ChannelAdapter> adapters) {
		Map<NotificationChannel, ChannelAdapter> map = new EnumMap<>(NotificationChannel.class);
		for (ChannelAdapter adapter : adapters) {
			ChannelAdapter previous = map.putIfAbsent(adapter.channel(), adapter);
			if (previous != null) {
				throw new IllegalStateException("Two adapters for channel " + adapter.channel() + ": "
						+ previous.getClass().getName() + " and " + adapter.getClass().getName());
			}
		}
		for (NotificationChannel channel : NotificationChannel.values()) {
			if (!map.containsKey(channel)) {
				throw new IllegalStateException("No adapter for channel " + channel + ": set "
						+ ChannelAdapterConfiguration.adapterProperty(channel)
						+ ". Only 'fake' exists until the providers are chosen (decision H.3 for SMS).");
			}
		}
		this.byChannel = map;
	}

	/** The adapter of a channel. */
	public ChannelAdapter of(NotificationChannel channel) {
		return Objects.requireNonNull(byChannel.get(channel), "adapter");
	}

}
