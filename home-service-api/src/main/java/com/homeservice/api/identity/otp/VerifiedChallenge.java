package com.homeservice.api.identity.otp;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.identity.AccountType;

/** A code that was verified: the phone number is proven to belong to the caller. */
public record VerifiedChallenge(UUID challengeId, String phoneNumber, AccountType accountType, Instant verifiedAt) {

	/** Never shows the phone number. */
	@Override
	public String toString() {
		return "VerifiedChallenge[challengeId=" + challengeId + ", accountType=" + accountType + "]";
	}

}
