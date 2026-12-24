package com.homeservice.api.identity.otp;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.identity.persistence.OtpChallengeEntity;

/**
 * A code to deliver. The text of the SMS is not here: it comes from the notification templates,
 * in the requested language (P0.14).
 * @param language BCP 47 language for the message, or {@code null} for the market's default
 */
public record OtpMessage(UUID challengeId, UUID marketId, String phoneNumber, String code,
		OtpChallengeEntity.Purpose purpose, @Nullable String language, Instant expiresAt) {

	/** Never shows the phone number or the code. */
	@Override
	public String toString() {
		return "OtpMessage[challengeId=" + challengeId + ", purpose=" + purpose + "]";
	}

}
