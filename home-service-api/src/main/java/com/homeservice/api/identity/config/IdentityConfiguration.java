package com.homeservice.api.identity.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import com.homeservice.api.identity.otp.DisabledOtpSender;
import com.homeservice.api.identity.otp.FakeOtpSender;
import com.homeservice.api.identity.staff.DisabledStaffIdentityVerifier;
import com.homeservice.api.identity.staff.StaffIdentityVerifier;

/**
 * Wires the identity module's settings, secrets and adapters.
 * <p>
 * Two guards keep test conveniences out of deployed environments: generated secrets are refused
 * in staging and prod, and the fake OTP sender exists only in the local and test profiles, so
 * {@code sender: fake} elsewhere fails at start-up for lack of an {@code OtpSender}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ IdentityProperties.class, OwnerAccountProperties.class })
class IdentityConfiguration {

	private static final String SENDER = "home-service.identity.otp.sender";

	@Bean
	IdentitySecrets identitySecrets(IdentityProperties properties, Environment environment) {
		if (properties.generateMissingSecrets() && environment.acceptsProfiles(Profiles.of("staging | prod"))) {
			throw new IllegalStateException("home-service.identity.generate-missing-secrets is not allowed in staging or prod");
		}
		return IdentitySecrets.load(properties.tokens().signingKey(), properties.tokens().signingKeyId(),
				properties.otp().hashKey(), properties.generateMissingSecrets());
	}

	@Bean
	@Profile({ "local", "test" })
	@ConditionalOnProperty(name = SENDER, havingValue = "fake")
	FakeOtpSender fakeOtpSender() {
		return new FakeOtpSender();
	}

	@Bean
	@ConditionalOnProperty(name = SENDER, havingValue = "disabled", matchIfMissing = true)
	DisabledOtpSender disabledOtpSender() {
		return new DisabledOtpSender();
	}

	/**
	 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 2, decision D5).
	 * Until the staff identity provider is chosen, staff sign-in is unavailable. The adapter for the
	 * chosen provider replaces this bean.
	 */
	@Bean
	@ConditionalOnMissingBean
	StaffIdentityVerifier staffIdentityVerifier() {
		return new DisabledStaffIdentityVerifier();
	}

}
