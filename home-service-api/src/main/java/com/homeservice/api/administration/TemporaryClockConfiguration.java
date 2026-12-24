package com.homeservice.api.administration;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * TEMPORARY: a UTC {@link Clock} bean for the status history and audit log until the shared
 * kernel provides the application's {@code Clock} (task P0.05). Remove this class once P0.05 is
 * merged; nothing else changes, because both classes only inject {@code Clock}.
 */
@Configuration(proxyBeanMethods = false)
class TemporaryClockConfiguration {

	@Bean
	@ConditionalOnMissingBean
	Clock clock() {
		return Clock.systemUTC();
	}

}
