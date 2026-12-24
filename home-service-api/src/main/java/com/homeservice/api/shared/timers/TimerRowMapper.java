package com.homeservice.api.shared.timers;

import static com.homeservice.api.shared.work.SqlTimestamps.instant;
import static com.homeservice.api.shared.work.SqlTimestamps.nullableInstant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.RowMapper;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads a {@code shared_timer} row. */
final class TimerRowMapper implements RowMapper<Timer> {

	private static final TypeReference<Map<String, String>> PAYLOAD_TYPE = new TypeReference<>() {
	};

	private final JsonMapper jsonMapper;

	TimerRowMapper(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	@Override
	public Timer mapRow(ResultSet rs, int rowNum) throws SQLException {
		return new Timer(rs.getObject("id", UUID.class),
				TimerTarget.of(rs.getString("target_type"), rs.getObject("target_id", UUID.class)),
				rs.getString("action"), rs.getObject("market_id", UUID.class), jsonMapper.readValue(rs.getString("payload"), PAYLOAD_TYPE),
				rs.getString("idempotency_key"), instant(rs, "due_at"), TimerStatus.valueOf(rs.getString("status")),
				rs.getInt("attempts"), instant(rs, "next_attempt_at"), rs.getString("last_error"),
				instant(rs, "created_at"), nullableInstant(rs, "fired_at"), nullableInstant(rs, "cancelled_at"));
	}

}
