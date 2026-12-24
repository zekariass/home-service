package com.homeservice.api.shared.inbox;

import static com.homeservice.api.shared.work.SqlTimestamps.instant;
import static com.homeservice.api.shared.work.SqlTimestamps.nullableInstant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads a {@code shared_webhook_inbox} row. */
final class WebhookRowMapper implements RowMapper<WebhookMessage> {

	private static final TypeReference<Map<String, String>> HEADERS_TYPE = new TypeReference<>() {
	};

	private final JsonMapper jsonMapper;

	WebhookRowMapper(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	@Override
	public WebhookMessage mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new WebhookMessage(rs.getObject("id", UUID.class), rs.getString("source"),
				rs.getString("external_event_id"), rs.getObject("market_id", UUID.class), jsonMapper.readValue(rs.getString("headers"), HEADERS_TYPE),
				rs.getString("payload"), instant(rs, "received_at"), WebhookStatus.valueOf(rs.getString("status")),
				rs.getInt("attempts"), rs.getString("last_error"), nullableInstant(rs, "processed_at"));
	}

}
