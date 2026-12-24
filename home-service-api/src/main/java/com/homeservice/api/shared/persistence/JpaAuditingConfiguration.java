package com.homeservice.api.shared.persistence;

import java.time.Clock;
import java.util.Optional;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * Spring Data auditing fills {@link BaseEntity}'s {@code created_at} and {@code updated_at}, using
 * the application {@link Clock} so tests control the time.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaAuditing(dateTimeProviderRef = "clockDateTimeProvider")
class JpaAuditingConfiguration {

	@Bean
	DateTimeProvider clockDateTimeProvider(Clock clock) {
		return () -> Optional.of(clock.instant());
	}

}
