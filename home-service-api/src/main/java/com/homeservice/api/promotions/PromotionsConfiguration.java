package com.homeservice.api.promotions;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PromotionsProperties.class)
class PromotionsConfiguration {

	/** As the payment and training modules' development profiles: anything else is production. */
	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	@Bean
	PromotionsSecrets promotionsSecrets(PromotionsProperties properties, Environment environment) {
		return PromotionsSecrets.load(properties, environment.acceptsProfiles(DEVELOPMENT_PROFILES));
	}

}
