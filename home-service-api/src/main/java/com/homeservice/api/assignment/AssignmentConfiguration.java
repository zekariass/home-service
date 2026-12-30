package com.homeservice.api.assignment;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Registers assignment's settings, and checks at start-up that the connection pool leaves room for
 * the candidate searches and the slot assessments of the assignment steps, which share one
 * admission limit ({@link AssignmentProperties#maxConcurrentSearches}): their connections (two each,
 * at most) and the {@link ProviderChecks} threads' must be at most half the pool. An assignment step
 * holds no connection while its assessment runs (it runs before the step's transaction), so the
 * steps themselves take one connection each, from the other half.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ AssignmentProperties.class, AssignmentIdempotency.Secrets.class })
class AssignmentConfiguration implements InitializingBean {

	/** Hikari's own default, when the pool size is not configured. */
	private static final int HIKARI_DEFAULT_POOL_SIZE = 10;

	private final AssignmentProperties properties;

	private final Environment environment;

	AssignmentConfiguration(AssignmentProperties properties, Environment environment) {
		this.properties = properties;
		this.environment = environment;
	}

	@Override
	public void afterPropertiesSet() {
		int pool = this.environment.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class,
				HIKARI_DEFAULT_POOL_SIZE);
		requirePoolRoom(pool, this.properties.maxConcurrentSearches());
	}

	static void requirePoolRoom(int poolSize, int maxConcurrentSearches) {
		int needed = 2 * maxConcurrentSearches + ProviderChecks.THREADS;
		if (needed * 2 > poolSize) {
			throw new IllegalStateException(("home-service.assignment.max-concurrent-searches %d needs up to %d "
					+ "connections for candidate searches and slot assessments; spring.datasource.hikari.maximum-pool-size "
					+ "%d must be at least twice that")
				.formatted(maxConcurrentSearches, needed, poolSize));
		}
	}

}
