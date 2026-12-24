package com.homeservice.api.shared.events;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.homeservice.api.shared.work.StuckWorkGauge;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Outbox and idempotent-consumer beans. {@code @EnableScheduling} runs the housekeeping and Spring
 * Modulith's staleness monitor; business deadlines use {@code shared.timers}, never
 * {@code @Scheduled}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(EventsProperties.class)
class EventsConfiguration {

	/** Static and infrastructure-role, so every auto-proxy creator applies it to listener beans. */
	@Bean
	@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
	static EventMarketScopeAdvisor eventMarketScopeAdvisor() {
		return new EventMarketScopeAdvisor();
	}

	@Bean
	JdbcProcessedEvents processedEvents(JdbcClient jdbc, Clock clock) {
		return new JdbcProcessedEvents(jdbc, clock);
	}

	@Bean
	EventPublicationHousekeeping eventPublicationHousekeeping(FailedEventPublications failedPublications,
			CompletedEventPublications completedPublications, JdbcProcessedEvents processedEvents,
			EventsProperties properties, Clock clock) {
		return new EventPublicationHousekeeping(failedPublications, completedPublications, processedEvents,
				properties, clock);
	}

	@Bean
	SmartInitializingSingleton abandonedPublicationsGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.events.abandoned",
				"Event publications whose listener failed on every allowed attempt", jdbc,
				"SELECT count(*) FROM event_publication WHERE status = 'ABANDONED'"));
	}

	/** The resubmission backlog: a growing value means a listener keeps failing. */
	@Bean
	SmartInitializingSingleton failedPublicationsGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.events.failed",
				"Event publications whose listener failed and that wait for resubmission", jdbc,
				"SELECT count(*) FROM event_publication WHERE status = 'FAILED'"));
	}

}
