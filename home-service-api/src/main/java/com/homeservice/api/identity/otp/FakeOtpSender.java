package com.homeservice.api.identity.otp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fake SMS adapter for the local and test profiles: it sends nothing and keeps the most recent
 * messages in memory, where tests read the code. It never logs the phone number or the code.
 */
public class FakeOtpSender implements OtpSender {

	static final int CAPACITY = 1000;

	private static final Logger log = LoggerFactory.getLogger(FakeOtpSender.class);

	private final Map<UUID, OtpMessage> messages = new LinkedHashMap<>(16, 0.75f, false) {

		@Override
		protected boolean removeEldestEntry(Map.Entry<UUID, OtpMessage> eldest) {
			return size() > CAPACITY;
		}

	};

	@Override
	public synchronized void send(OtpMessage message) {
		messages.put(message.challengeId(), message);
		log.info("Fake SMS adapter: kept the code for challenge {} in memory; nothing was sent", message.challengeId());
	}

	/** The message "sent" for a challenge, for tests. */
	public synchronized Optional<OtpMessage> messageFor(UUID challengeId) {
		return Optional.ofNullable(messages.get(challengeId));
	}

	/** The code "sent" for a challenge, for tests. */
	public Optional<String> codeFor(UUID challengeId) {
		return messageFor(challengeId).map(OtpMessage::code);
	}

	public synchronized void clear() {
		messages.clear();
	}

}
