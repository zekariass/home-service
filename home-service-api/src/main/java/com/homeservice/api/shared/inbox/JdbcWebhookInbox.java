package com.homeservice.api.shared.inbox;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/** {@link WebhookInbox} on the {@code shared_webhook_inbox} table. */
class JdbcWebhookInbox implements WebhookInbox {

	/** Headers that carry credentials. They are never stored, whatever the source. */
	static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxy-authorization", "cookie",
			"set-cookie", "x-api-key");

	private final JdbcClient jdbc;

	private final Clock clock;

	private final JsonMapper jsonMapper;

	private final RowMapper<WebhookMessage> rowMapper;

	private final List<WebhookRedactor> redactors;

	JdbcWebhookInbox(JdbcClient jdbc, Clock clock, JsonMapper jsonMapper, RowMapper<WebhookMessage> rowMapper,
			List<WebhookRedactor> redactors) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.jsonMapper = jsonMapper;
		this.rowMapper = rowMapper;
		this.redactors = List.copyOf(redactors);
	}

	@Override
	@Transactional
	public WebhookReceipt store(InboundWebhook webhook) {
		InboundWebhook redacted = redact(webhook);
		Instant now = clock.instant();
		// TEMPORARY: random UUIDs until P0.05 adds the shared UUIDv7 generator (AGENTS.md section 7).
		UUID id = UUID.randomUUID();
		Optional<UUID> inserted = jdbc.sql("""
				INSERT INTO shared_webhook_inbox (id, source, external_event_id, headers, payload, received_at, status,
				  attempts, next_attempt_at)
				VALUES (:id, :source, :externalEventId, CAST(:headers AS jsonb), :payload, :now, 'RECEIVED', 0, :now)
				ON CONFLICT (source, external_event_id) DO NOTHING
				RETURNING id
				""")
			.param("id", id)
			.param("source", redacted.source())
			.param("externalEventId", redacted.externalEventId())
			.param("headers", jsonMapper.writeValueAsString(redacted.headers()))
			.param("payload", redacted.payload())
			.param("now", timestamp(now))
			.query(UUID.class)
			.optional();
		if (inserted.isPresent()) {
			return new WebhookReceipt(inserted.get(), false);
		}
		UUID existing = jdbc.sql("""
				SELECT id FROM shared_webhook_inbox WHERE source = :source AND external_event_id = :externalEventId
				""")
			.param("source", redacted.source())
			.param("externalEventId", redacted.externalEventId())
			.query(UUID.class)
			.single();
		return new WebhookReceipt(existing, true);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<WebhookMessage> find(UUID messageId) {
		return jdbc.sql("SELECT * FROM shared_webhook_inbox WHERE id = :id")
			.param("id", messageId)
			.query(rowMapper)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<WebhookMessage> find(String source, String externalEventId) {
		return jdbc.sql("SELECT * FROM shared_webhook_inbox WHERE source = :source AND external_event_id = :externalEventId")
			.param("source", source)
			.param("externalEventId", externalEventId)
			.query(rowMapper)
			.optional();
	}

	private InboundWebhook redact(InboundWebhook webhook) {
		Map<String, String> headers = new HashMap<>(webhook.headers());
		headers.keySet().removeAll(CREDENTIAL_HEADERS);
		InboundWebhook redacted = webhook.withHeaders(headers);
		for (WebhookRedactor redactor : redactors) {
			if (redactor.source().equals(webhook.source())) {
				redacted = redactor.redact(redacted);
			}
		}
		if (!redacted.source().equals(webhook.source())
				|| !redacted.externalEventId().equals(webhook.externalEventId())) {
			throw new IllegalStateException("A WebhookRedactor for '" + webhook.source()
					+ "' changed the source or external event ID");
		}
		return redacted;
	}

}
