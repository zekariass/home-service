package com.homeservice.api.communications.directory;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.RecipientDirectory;

/**
 * A recipient directory for the local and test profiles: every recipient has an obviously fake
 * address on every channel, derived from its ID ({@code fake-sms:customer:<id>}), unless a test has
 * made it unreachable there. Holds no personal data.
 */
public class FakeRecipientDirectory implements RecipientDirectory {

	private final Set<String> unreachable = ConcurrentHashMap.newKeySet();

	@Override
	public Optional<String> address(Recipient recipient, NotificationChannel channel) {
		String address = addressOf(recipient, channel);
		return unreachable.contains(address) ? Optional.empty() : Optional.of(address);
	}

	/** The fake address of a recipient on a channel. */
	public static String addressOf(Recipient recipient, NotificationChannel channel) {
		if (channel == NotificationChannel.IN_APP) {
			return recipient.id().toString();
		}
		return "fake-" + channel.name().toLowerCase(Locale.ROOT) + ":" + recipient.type().name().toLowerCase(Locale.ROOT)
				+ ":" + recipient.id();
	}

	// Test hooks.

	/** The recipient has no address on the channel until {@link #makeReachable}. */
	public void makeUnreachable(Recipient recipient, NotificationChannel channel) {
		unreachable.add(addressOf(recipient, channel));
	}

	public void makeReachable(Recipient recipient, NotificationChannel channel) {
		unreachable.remove(addressOf(recipient, channel));
	}

}
