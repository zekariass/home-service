package com.homeservice.api.scheduling.persistence;

import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import org.jspecify.annotations.Nullable;

/** Weekdays as ISO names in week order, comma-separated: {@code MONDAY,WEDNESDAY,FRIDAY}. */
@Converter
class WeekdaysConverter implements AttributeConverter<@Nullable Set<DayOfWeek>, @Nullable String> {

	@Override
	public @Nullable String convertToDatabaseColumn(@Nullable Set<DayOfWeek> days) {
		if (days == null) {
			return null;
		}
		return EnumSet.copyOf(days).stream().map(DayOfWeek::name).collect(Collectors.joining(","));
	}

	@Override
	public @Nullable Set<DayOfWeek> convertToEntityAttribute(@Nullable String column) {
		if (column == null) {
			return null;
		}
		EnumSet<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
		Arrays.stream(column.split(",")).map(DayOfWeek::valueOf).forEach(days::add);
		return Collections.unmodifiableSet(days);
	}

}
