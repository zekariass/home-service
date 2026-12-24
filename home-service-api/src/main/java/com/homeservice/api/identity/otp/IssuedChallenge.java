package com.homeservice.api.identity.otp;

import java.time.Instant;
import java.util.UUID;

/**
 * A code that was sent.
 * @param resendAvailableAt the earliest time another code can be requested for the phone
 */
public record IssuedChallenge(UUID challengeId, Instant expiresAt, Instant resendAvailableAt, int codeLength) {

}
