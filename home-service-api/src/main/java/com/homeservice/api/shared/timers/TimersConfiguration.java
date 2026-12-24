package com.homeservice.api.shared.timers;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.shared.work.DurableWorkQueue;
import com.homeservice.api.shared.work.QueueWorker;
import com.homeservice.api.shared.work.StuckWorkGauge;

import io.micrometer.core.instrument.MeterRegistry;

import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TimersProperties.class)
class TimersConfiguration {

	@Bean
	JdbcTimers timers(JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock,
			JsonMapper jsonMapper, TimersProperties properties) {
		return new JdbcTimers(jdbc, transactionManager, clock, jsonMapper, new TimerRowMapper(jsonMapper),
				properties.getMaxPayloadBytes());
	}

	@Bean
	DurableWorkQueue<Timer> timerQueue(JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock,
			JsonMapper jsonMapper) {
		return new DurableWorkQueue<>(TimerScheduler.TABLE, jdbc, transactionManager, clock,
				new TimerRowMapper(jsonMapper));
	}

	@Bean
	TimerScheduler timerScheduler(DurableWorkQueue<Timer> timerQueue, ObjectProvider<TimerHandler> handlers,
			TimersProperties properties) {
		return new TimerScheduler(timerQueue, handlers.orderedStream().toList(),
				settings(properties, QueueWorker.newWorkerId("timers")), properties.isEnabled());
	}

	@Bean
	SmartInitializingSingleton deadTimersGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.timers.dead",
				"Timers whose handler failed on every allowed attempt", jdbc,
				"SELECT count(*) FROM shared_timer WHERE status = 'DEAD'"));
	}

	/** How far behind the timer schedulers are; uses the due index. */
	@Bean
	SmartInitializingSingleton timerLagGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.timers.lag",
				"How overdue the oldest due scheduled timer is (database time); 0 when none is due", "seconds", jdbc,
				"""
				SELECT COALESCE(EXTRACT(EPOCH FROM now() - min(next_attempt_at)), 0) FROM shared_timer
				WHERE status = 'SCHEDULED' AND next_attempt_at <= now()
				"""));
	}

	static QueueWorker.Settings settings(TimersProperties properties, String workerId) {
		return new QueueWorker.Settings(workerId, properties.getPollInterval(), properties.getBatchSize(),
				properties.getLease(), properties.getExecutionTimeout(), properties.getRetry().toPolicy(),
				properties.getShutdownTimeout());
	}

}
