package com.homeservice.api.shared.events;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Outbox and idempotent-consumer beans. {@code @EnableScheduling} runs the housekeeping and Spring
 * Modulith's staleness monitor; business deadlines use {@code shared.timers}, never
 * {@code @Scheduled}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(EventsProperties.class)
class EventsConfiguration {

	@Bean
	JdbcProcessedEvents processedEvents(JdbcClient jdbc, Clock clock) {
		return new JdbcProcessedEvents(jdbc, clock);
	}

	@Bean
	EventPublicationHousekeeping eventPublicationHousekeeping(FailedEventPublications failedPublications,
			CompletedEventPublications completedPublications, JdbcProcessedEvents processedEvents,
			EventsProperties properties) {
		return new EventPublicationHousekeeping(failedPublications, completedPublications, processedEvents,
				properties);
	}

}
