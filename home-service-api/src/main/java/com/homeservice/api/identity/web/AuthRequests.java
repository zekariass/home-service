package com.homeservice.api.identity.web;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.identity.AccountType;

/** Request bodies of the sign-in operations. Each redacts its secrets and personal data in {@code toString}. */
final class AuthRequests {

	static final String PHONE_NUMBER = "^\\+[1-9][0-9]{7,14}$";

	static final String DEVICE_ID = "^[A-Za-z0-9._:-]{8,128}$";

	static final String CODE = "^[0-9]{4,10}$";

	private AuthRequests() {
	}

	/** Contract schema {@code SignInChallengeRequest}. */
	record SignInChallenge(@NotNull @Pattern(regexp = PHONE_NUMBER) String phoneNumber, @NotNull AccountType accountType,
			@Nullable @Pattern(regexp = "^[a-z]{2,3}$") String language) {

		@Override
		public String toString() {
			return "SignInChallenge[accountType=" + accountType + "]";
		}

	}

	/** Contract schema {@code SignInVerificationRequest}. */
	record SignInVerification(@NotNull UUID challengeId, @NotNull @Pattern(regexp = CODE) String code,
			@NotNull @Pattern(regexp = DEVICE_ID) String deviceId) {

		@Override
		public String toString() {
			return "SignInVerification[challengeId=" + challengeId + "]";
		}

	}

	/** Contract schema {@code StepUpVerificationRequest}. */
	record StepUpVerification(@NotNull UUID challengeId, @NotNull @Pattern(regexp = CODE) String code) {

		@Override
		public String toString() {
			return "StepUpVerification[challengeId=" + challengeId + "]";
		}

	}

	/** Contract schema {@code RefreshRequest}. */
	record Refresh(@NotNull @Size(min = 1, max = 256) String refreshToken,
			@NotNull @Pattern(regexp = DEVICE_ID) String deviceId) {

		@Override
		public String toString() {
			return "Refresh[redacted]";
		}

	}

}
