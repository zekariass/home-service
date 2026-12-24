package com.homeservice.api.administration.versionstore;

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigApprovalAuthority;

/**
 * Wiring for versioned configuration.
 */
@Configuration(proxyBeanMethods = false)
class ConfigVersioningConfiguration {

	/** Every registered {@code ConfigType}, checked at start-up. */
	@Bean
	ConfigTypeRegistry configTypeRegistry(ConfigurableListableBeanFactory beanFactory) {
		return ConfigTypeRegistry.of(beanFactory);
	}

	/**
	 * PROVISIONAL approval rule until P0.12 (identity and access) registers its own
	 * {@link ConfigApprovalAuthority}. OPEN-QUESTION: who may approve configuration changes,
	 * https://github.com/zekariass/home-service/issues/22.
	 */
	@Bean
	@ConditionalOnMissingBean(ConfigApprovalAuthority.class)
	ProvisionalConfigApprovalAuthority provisionalConfigApprovalAuthority() {
		return new ProvisionalConfigApprovalAuthority();
	}

}
