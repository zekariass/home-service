package com.homeservice.api.shared.client;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Registers the website server's key check and the client addresses. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WebsiteServerProperties.class)
class ClientConfiguration {

	/** As billing's development profiles: anything else is treated as production. */
	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	@Bean
	WebsiteServerKeys websiteServerKeys(WebsiteServerProperties properties, Environment environment) {
		return WebsiteServerKeys.load(properties, !environment.acceptsProfiles(DEVELOPMENT_PROFILES));
	}

	@Bean
	ClientAddresses clientAddresses(WebsiteServerKeys keys) {
		return new ClientAddresses(keys);
	}

}
