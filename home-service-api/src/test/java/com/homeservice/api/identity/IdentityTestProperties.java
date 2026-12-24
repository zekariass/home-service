package com.homeservice.api.identity;

import java.time.Duration;
import java.util.Set;

import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.config.IdentityProperties.Otp;
import com.homeservice.api.identity.config.IdentityProperties.Sender;
import com.homeservice.api.identity.config.IdentityProperties.SignInPhones;
import com.homeservice.api.identity.config.IdentityProperties.StepUp;
import com.homeservice.api.identity.config.IdentityProperties.Tokens;
import com.homeservice.api.markets.PhoneNumberKind;

/** Identity settings for unit tests, matching the illustrative values in application.yaml. */
public final class IdentityTestProperties {

	private IdentityTestProperties() {
	}

	public static IdentityProperties defaults() {
		return withStepUpMaxAge(Duration.ofMinutes(5));
	}

	public static IdentityProperties withStepUpMaxAge(Duration maxAge) {
		return new IdentityProperties(true,
				new Otp(Sender.FAKE, 6, Duration.ofMinutes(5), 5, 10, Duration.ofMinutes(60), Duration.ofMinutes(60),
						Duration.ofSeconds(60), 5, Duration.ofMinutes(60), 50, Duration.ofMinutes(10), 100,
						Duration.ofMinutes(10), null),
				new SignInPhones(Set.of(PhoneNumberKind.MOBILE, PhoneNumberKind.FIXED_LINE_OR_MOBILE), true),
				new Tokens("home-service-api", Duration.ofMinutes(10), Duration.ofMinutes(15), Duration.ofDays(30),
						Duration.ofDays(90), null, null),
				new StepUp(maxAge));
	}

}
