package com.homeservice.api.markets;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code calendar} section (markets.yaml CalendarSettingsContent): public holidays and the
 * weekly business hours in the market's time zone.
 */
public record CalendarSettings(String section, List<HolidaySetting> holidays, List<BusinessHoursSetting> businessHours,
		Boolean businessHoursIllustrative) implements MarketSettingsContent {

	/**
	 * AdminPublicHoliday: {@code month} and {@code day} for a fixed rule, {@code announcedDates} for
	 * ANNOUNCED.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record HolidaySetting(String code, List<SettingsText> names, HolidayDateRule dateRule, @Nullable Integer month,
			@Nullable Integer day, @Nullable List<LocalDate> announcedDates, Boolean active, Boolean illustrative) {

	}

	/** AdminBusinessHoursInterval: ISO day of week (1 Monday), {@code HH:mm} local times. */
	public record BusinessHoursSetting(Integer dayOfWeek, String opensAt, String closesAt) {

	}

}
