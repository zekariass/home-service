package com.homeservice.api.shared.inbox;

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
@EnableConfigurationProperties(WebhookInboxProperties.class)
class WebhookInboxConfiguration {

	@Bean
	JdbcWebhookInbox webhookInbox(JdbcClient jdbc, Clock clock, JsonMapper jsonMapper,
			ObjectProvider<WebhookRedactor> redactors) {
		return new JdbcWebhookInbox(jdbc, clock, jsonMapper, new WebhookRowMapper(jsonMapper),
				redactors.orderedStream().toList());
	}

	@Bean
	DurableWorkQueue<WebhookMessage> webhookInboxQueue(JdbcClient jdbc, PlatformTransactionManager transactionManager,
			Clock clock, JsonMapper jsonMapper) {
		return new DurableWorkQueue<>(WebhookInboxProcessor.TABLE, jdbc, transactionManager, clock,
				new WebhookRowMapper(jsonMapper));
	}

	@Bean
	WebhookInboxProcessor webhookInboxProcessor(DurableWorkQueue<WebhookMessage> webhookInboxQueue,
			ObjectProvider<WebhookHandler> handlers, WebhookInboxProperties properties) {
		return new WebhookInboxProcessor(webhookInboxQueue, handlers.orderedStream().toList(),
				settings(properties, QueueWorker.newWorkerId("inbox")), properties.isEnabled());
	}

	@Bean
	SmartInitializingSingleton deadWebhooksGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.inbox.dead",
				"Inbox messages whose handler failed on every allowed attempt", jdbc,
				"SELECT count(*) FROM shared_webhook_inbox WHERE status = 'DEAD'"));
	}

	/** How far behind the inbox processors are; uses the due index. */
	@Bean
	SmartInitializingSingleton webhookLagGauge(ObjectProvider<MeterRegistry> registry, JdbcClient jdbc) {
		return () -> registry.ifAvailable(meters -> StuckWorkGauge.register(meters, "homeservice.inbox.lag",
				"How overdue the oldest waiting inbox message is (database time); 0 when none is due", "seconds",
				jdbc, """
				SELECT COALESCE(EXTRACT(EPOCH FROM now() - min(next_attempt_at)), 0) FROM shared_webhook_inbox
				WHERE status = 'RECEIVED' AND next_attempt_at <= now()
				"""));
	}

	static QueueWorker.Settings settings(WebhookInboxProperties properties, String workerId) {
		return new QueueWorker.Settings(workerId, properties.getPollInterval(), properties.getBatchSize(),
				properties.getLease(), properties.getExecutionTimeout(), properties.getRetry().toPolicy(),
				properties.getShutdownTimeout());
	}

}
