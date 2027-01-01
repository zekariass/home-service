package com.homeservice.api.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Service;

import com.homeservice.api.identity.config.IdentityProperties;

/**
 * Step-up verification for sensitive actions (Design §15.10, §16: changing the payout account or
 * the phone number, large refunds; SIM-swap aware sessions). A module calls {@link #require} at the
 * start of such an action. It passes only if the signed-in user proved who they are recently:
 * customers and providers by verifying a step-up OTP (or signing in), staff through their identity
 * provider.
 * <p>
 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 1). How recent is
 * recent enough is not in the design; {@code home-service.identity.step-up.max-age} is illustrative.
 */
@Service
public class StepUpVerification {

	private final Duration maxAge;

	private final Clock clock;

	StepUpVerification(IdentityProperties properties, Clock clock) {
		this.maxAge = properties.stepUp().maxAge();
		this.clock = clock;
	}

	/** How recent a sign-in must be. */
	Duration maxAge() {
		return this.maxAge;
	}

	/**
	 * @throws AuthenticationRequiredException (401) if no one is signed in
	 * @throws StepUpRequiredException (401, problem type {@value StepUpRequiredException#TYPE}) if
	 * the last verification is older than the allowed age
	 */
	public void require() {
		AuthenticatedUser user = CurrentUser.require();
		Instant freshUntil = user.authenticatedAt().plus(maxAge);
		if (!clock.instant().isBefore(freshUntil)) {
			throw new StepUpRequiredException(maxAge);
		}
	}

}
