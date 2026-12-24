package com.homeservice.api.shared.work;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A gauge on work that is stuck or late: dead timers and inbox messages, abandoned and failed
 * event publications, and how overdue the oldest due timer or message is. The value is read from
 * the database on every scrape; a failing query reports NaN rather than breaking the metrics
 * endpoint.
 * <p>
 * The value is database-wide, and every API instance reports the same one. Alerts and dashboards
 * must therefore aggregate across instances with {@code max}, never {@code sum}, which would
 * multiply it by the number of instances.
 */
public final class StuckWorkGauge {

	private static final Logger log = LoggerFactory.getLogger(StuckWorkGauge.class);

	private StuckWorkGauge() {
	}

	/**
	 * Registers {@code name} as the count {@code countSql} returns, a constant
	 * {@code SELECT count(*) ...} without parameters. Alert when it is above zero.
	 */
	public static void register(MeterRegistry registry, String name, String description, JdbcClient jdbc,
			String countSql) {
		register(registry, name, description, null, jdbc, countSql);
	}

	/**
	 * Registers {@code name} as the single number {@code sql} returns, a constant query without
	 * parameters, in {@code baseUnit} (for example {@code seconds}).
	 */
	public static void register(MeterRegistry registry, String name, String description, @Nullable String baseUnit,
			JdbcClient jdbc, String sql) {
		Gauge.Builder<?> gauge = Gauge.builder(name, () -> read(jdbc, sql, name)).description(description);
		if (baseUnit != null) {
			gauge.baseUnit(baseUnit);
		}
		gauge.register(registry);
	}

	private static double read(JdbcClient jdbc, String sql, String name) {
		try {
			Number value = jdbc.sql(sql).query(Number.class).single();
			return value.doubleValue();
		}
		catch (RuntimeException failure) {
			log.warn("Gauge {} could not be read", name, failure);
			return Double.NaN;
		}
	}

}
