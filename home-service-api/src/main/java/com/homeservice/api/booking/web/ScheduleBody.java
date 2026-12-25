package com.homeservice.api.booking.web;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A schedule as the contract writes it (Schedule): one visit, or weekly slots. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type",
		visible = true)
@JsonSubTypes({ @JsonSubTypes.Type(value = ScheduleBody.OneTime.class, name = "ONE_TIME"),
		@JsonSubTypes.Type(value = ScheduleBody.Weekly.class, name = "WEEKLY") })
sealed interface ScheduleBody permits ScheduleBody.OneTime, ScheduleBody.Weekly {

	String TIME_OF_DAY = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

	DateTimeFormatter HOURS_MINUTES = DateTimeFormatter.ofPattern("HH:mm");

	ScheduleRule toRule();

	static ScheduleBody from(ScheduleRule rule) {
		return switch (rule) {
			case ScheduleRule.OneTime visit -> new OneTime("ONE_TIME", visit.date(),
					visit.startTime().format(HOURS_MINUTES), (int) visit.duration().toMinutes());
			case ScheduleRule.Weekly weekly -> new Weekly("WEEKLY", weekly.startsOn(), weekly.endsOn(),
					weekly.days().stream().sorted().toList(), weekly.startTime().format(HOURS_MINUTES),
					(int) weekly.duration().toMinutes(), weekly.intervalWeeks());
		};
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record OneTime(@NotNull String type, @NotNull LocalDate date,
			@NotNull @Pattern(regexp = TIME_OF_DAY) String startTime,
			@NotNull @Min(1) @Max(1440) Integer durationMinutes) implements ScheduleBody {

		@Override
		public ScheduleRule toRule() {
			return new ScheduleRule.OneTime(this.date, LocalTime.parse(this.startTime),
					Duration.ofMinutes(this.durationMinutes));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Weekly(@NotNull String type, @NotNull LocalDate startsOn,
			@Nullable LocalDate endsOn, @NotNull @Size(min = 1, max = 7) List<DayOfWeek> days,
			@NotNull @Pattern(regexp = TIME_OF_DAY) String startTime,
			@NotNull @Min(1) @Max(1440) Integer durationMinutes, @NotNull @Min(1) Integer intervalWeeks)
			implements ScheduleBody {

		@Override
		public ScheduleRule toRule() {
			Set<DayOfWeek> weekdays = EnumSet.noneOf(DayOfWeek.class);
			weekdays.addAll(this.days);
			return new ScheduleRule.Weekly(this.startsOn, this.endsOn, weekdays, LocalTime.parse(this.startTime),
					Duration.ofMinutes(this.durationMinutes), this.intervalWeeks);
		}

	}

}
