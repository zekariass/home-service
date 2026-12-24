package com.homeservice.api.shared.inbox;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.json.JsonMapper;

/** {@link WebhookInbox} on the {@code shared_webhook_inbox} table. */
class JdbcWebhookInbox implements WebhookInbox {

	private static final Logger log = LoggerFactory.getLogger(JdbcWebhookInbox.class);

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
		String payloadSha256 = sha256(webhook.payload());
		InboundWebhook redacted = redact(webhook);
		Instant now = clock.instant();
		UUID id = UuidV7.next();
		Optional<UUID> inserted = jdbc.sql("""
				INSERT INTO shared_webhook_inbox (id, source, external_event_id, market_id, headers, payload,
				  payload_sha256, received_at, status, attempts, next_attempt_at)
				VALUES (:id, :source, :externalEventId, :marketId, CAST(:headers AS jsonb), :payload, :payloadSha256,
				  :now, 'RECEIVED', 0, :now)
				ON CONFLICT (source, external_event_id) DO NOTHING
				RETURNING id
				""")
			.param("id", id)
			.param("source", redacted.source())
			.param("externalEventId", redacted.externalEventId())
			.param("marketId", redacted.marketId())
			.param("headers", jsonMapper.writeValueAsString(redacted.headers()))
			.param("payload", redacted.payload())
			.param("payloadSha256", payloadSha256)
			.param("now", timestamp(now))
			.query(UUID.class)
			.optional();
		if (inserted.isPresent()) {
			return new WebhookReceipt(inserted.get(), false, false);
		}
		// The ID is taken. Only a message in the webhook's own market is a duplicate we may report.
		Optional<StoredDigest> sameMarket = jdbc.sql("""
				SELECT id, payload_sha256 FROM shared_webhook_inbox
				WHERE source = :source AND external_event_id = :externalEventId AND market_id = :marketId
				""")
			.param("source", redacted.source())
			.param("externalEventId", redacted.externalEventId())
			.param("marketId", redacted.marketId())
			.query((rs, rowNum) -> new StoredDigest(rs.getObject("id", UUID.class), rs.getString("payload_sha256")))
			.optional();
		if (sameMarket.isEmpty()) {
			log.warn("Webhook {} {} is already stored for another market; rejected", redacted.source(),
					redacted.externalEventId());
			throw new WebhookMarketConflictException(redacted.source(), redacted.externalEventId());
		}
		StoredDigest existing = sameMarket.get();
		boolean mismatch = !existing.payloadSha256().equals(payloadSha256);
		if (mismatch) {
			// Never log the payload itself: it may hold personal or payment data.
			log.warn("Webhook {} {} arrived again with a different body; kept the stored message {} and dropped "
					+ "the new body", redacted.source(), redacted.externalEventId(), existing.id());
		}
		return new WebhookReceipt(existing.id(), true, mismatch);
	}

	private record StoredDigest(UUID id, String payloadSha256) {
	}

	private static String sha256(String payload) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException impossible) {
			// Every Java platform must provide SHA-256.
			throw new IllegalStateException(impossible);
		}
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<WebhookMessage> find(UUID messageId) {
		UUID marketId = MarketScope.require();
		return jdbc.sql("SELECT * FROM shared_webhook_inbox WHERE id = :id AND market_id = :marketId")
			.param("id", messageId)
			.param("marketId", marketId)
			.query(rowMapper)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<WebhookMessage> find(String source, String externalEventId) {
		UUID marketId = MarketScope.require();
		return jdbc.sql("""
				SELECT * FROM shared_webhook_inbox
				WHERE source = :source AND external_event_id = :externalEventId AND market_id = :marketId
				""")
			.param("source", source)
			.param("marketId", marketId)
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
				|| !redacted.externalEventId().equals(webhook.externalEventId())
				|| !Objects.equals(redacted.marketId(), webhook.marketId())) {
			throw new IllegalStateException("A WebhookRedactor for '" + webhook.source()
					+ "' changed the source, external event ID or market");
		}
		return redacted;
	}

}
