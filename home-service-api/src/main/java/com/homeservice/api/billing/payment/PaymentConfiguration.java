package com.homeservice.api.billing.payment;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Registers {@link PaymentProperties} and the payment secrets. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ PaymentProperties.class, PaymentSecretsProperties.class })
class PaymentConfiguration {

	/** As the router's development profiles: anything else is treated as production. */
	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	@Bean
	PaymentSecrets paymentSecrets(PaymentSecretsProperties secrets, PaymentProperties payments,
			Environment environment) {
		return PaymentSecrets.load(secrets, payments, !environment.acceptsProfiles(DEVELOPMENT_PROFILES));
	}

}
