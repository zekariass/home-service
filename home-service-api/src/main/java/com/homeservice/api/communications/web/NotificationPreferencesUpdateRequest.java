package com.homeservice.api.communications.web;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.NotificationChannel;

/** Contract schema {@code NotificationPreferencesUpdate}. */
record NotificationPreferencesUpdateRequest(@NotNull @Valid @Nullable List<@NotNull @Valid ChannelChoice> channels) {

	/**
	 * The choices by channel.
	 * @throws DuplicateChannelException if a channel is listed twice
	 */
	Map<NotificationChannel, Boolean> choices() {
		Map<NotificationChannel, Boolean> choices = new EnumMap<>(NotificationChannel.class);
		for (ChannelChoice choice : (channels != null) ? channels : List.<ChannelChoice>of()) {
			if (choices.put(choice.channel(), choice.enabled()) != null) {
				throw new DuplicateChannelException();
			}
		}
		return choices;
	}

	/** Contract schema {@code ChannelChoice}. */
	record ChannelChoice(@NotNull NotificationChannel channel, @NotNull Boolean enabled) {

	}

}
