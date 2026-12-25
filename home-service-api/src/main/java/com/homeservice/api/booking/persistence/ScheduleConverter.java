package com.homeservice.api.booking.persistence;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.agreement.ScheduleRule;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A schedule as booking's contract writes it: {@code {"type": "ONE_TIME", "date", "startTime",
 * "durationMinutes"}} or {@code {"type": "WEEKLY", "startsOn", "endsOn", "days", "startTime",
 * "durationMinutes", "intervalWeeks"}}, mapped to scheduling's {@link ScheduleRule}.
 */
@Converter
class ScheduleConverter implements AttributeConverter<@Nullable ScheduleRule, @Nullable String> {

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable ScheduleRule rule) {
		if (rule == null) {
			return null;
		}
		ObjectNode json = BookingJson.MAPPER.createObjectNode();
		switch (rule) {
			case ScheduleRule.OneTime oneTime -> {
				json.put("type", "ONE_TIME");
				json.put("date", oneTime.date().toString());
			}
			case ScheduleRule.Weekly weekly -> {
				json.put("type", "WEEKLY");
				json.put("startsOn", weekly.startsOn().toString());
				if (weekly.endsOn() != null) {
					json.put("endsOn", weekly.endsOn().toString());
				}
				ArrayNode days = json.putArray("days");
				weekly.days().forEach(day -> days.add(day.name()));
				json.put("intervalWeeks", weekly.intervalWeeks());
			}
		}
		json.put("startTime", rule.startTime().toString());
		json.put("durationMinutes", rule.duration().toMinutes());
		return BookingJson.MAPPER.writeValueAsString(json);
	}

	@Override
	public @Nullable ScheduleRule convertToEntityAttribute(@Nullable String column) {
		if (column == null) {
			return null;
		}
		JsonNode json = BookingJson.MAPPER.readTree(column);
		LocalTime startTime = LocalTime.parse(json.get("startTime").asString());
		Duration duration = Duration.ofMinutes(json.get("durationMinutes").asLong());
		if ("ONE_TIME".equals(json.get("type").asString())) {
			return new ScheduleRule.OneTime(LocalDate.parse(json.get("date").asString()), startTime, duration);
		}
		Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
		json.get("days").forEach(day -> days.add(DayOfWeek.valueOf(day.asString())));
		JsonNode endsOn = json.get("endsOn");
		return new ScheduleRule.Weekly(LocalDate.parse(json.get("startsOn").asString()),
				(endsOn == null || endsOn.isNull()) ? null : LocalDate.parse(endsOn.asString()), days, startTime,
				duration, json.get("intervalWeeks").asInt());
	}

}
