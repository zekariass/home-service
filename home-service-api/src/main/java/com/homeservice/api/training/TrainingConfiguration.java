package com.homeservice.api.training;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TrainingProperties.class)
class TrainingConfiguration {

	/** As the payment module's development profiles: anything else is treated as production. */
	private static final Profiles DEVELOPMENT_PROFILES = Profiles.of("(local | test) & !(staging | prod)");

	@Bean
	TrainingSecrets trainingSecrets(TrainingProperties properties, Environment environment) {
		return TrainingSecrets.load(properties, environment.acceptsProfiles(DEVELOPMENT_PROFILES));
	}

}
