package com.homeservice.api.shared.work;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * TEMPORARY: a UTC system {@link Clock} until P0.05 adds the shared kernel's {@code Clock} bean.
 * Remove this class when P0.05 is merged. Timers, the inbox, the idempotent-consumer records and
 * Spring Modulith's event publication registry all read the time from the {@code Clock} bean.
 */
@Configuration(proxyBeanMethods = false)
class TemporaryClockConfiguration {

	@Bean
	@ConditionalOnMissingBean
	Clock clock() {
		return Clock.systemUTC();
	}

}
