package com.homeservice.api;

import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.actuate.info.InfoEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Placeholder security until identity and access is built (task P0.12): health and info are
 * public so that local checks and load balancers work, the read-only market reference data
 * ({@code GET /api/v1/markets/**}, P0.05) is public because clients need it before anyone signs
 * in, and every other request is denied. P0.12 replaces this class.
 */
@Configuration(proxyBeanMethods = false)
class TemporarySecurityConfiguration {

	@Bean
	SecurityFilterChain temporarySecurityFilterChain(HttpSecurity http) throws Exception {
		http.authorizeHttpRequests(requests -> requests
				.requestMatchers(EndpointRequest.to(HealthEndpoint.class, InfoEndpoint.class)).permitAll()
				.requestMatchers(HttpMethod.GET, "/api/v1/markets/**").permitAll()
				.anyRequest().denyAll());
		return http.build();
	}

}
