package com.homeservice.api.shared.work;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A gauge counting work that needs a person: dead timers and inbox messages, abandoned event
 * publications. Alert when it is above zero. The count is read from the database on every scrape;
 * a failing query reports NaN rather than breaking the metrics endpoint.
 */
public final class StuckWorkGauge {

	private static final Logger log = LoggerFactory.getLogger(StuckWorkGauge.class);

	private StuckWorkGauge() {
	}

	/**
	 * Registers {@code name} as the result of {@code countSql}, a constant
	 * {@code SELECT count(*) ...} without parameters.
	 */
	public static void register(MeterRegistry registry, String name, String description, JdbcClient jdbc,
			String countSql) {
		Gauge.builder(name, () -> count(jdbc, countSql, name)).description(description).register(registry);
	}

	private static double count(JdbcClient jdbc, String countSql, String name) {
		try {
			return jdbc.sql(countSql).query(Long.class).single();
		}
		catch (RuntimeException failure) {
			log.warn("Gauge {} could not be read", name, failure);
			return Double.NaN;
		}
	}

}
