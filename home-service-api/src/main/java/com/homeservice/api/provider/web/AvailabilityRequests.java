package com.homeservice.api.provider.web;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.provider.web.ProviderRequests.GeoPointInput;

/**
 * The request bodies of provider.yaml's availability, leave and provider-app operations. The
 * limits declared here are the contract's; rules a Bean Validation annotation cannot state (a
 * slot starting before it ends, at most five slots a day, slots only for changed hours) are
 * checked here and answered with 400. Free text is never logged: {@code toString} leaves it out.
 */
final class AvailabilityRequests {

	/** booking.yaml TimeOfDay: {@code HH:MM} on the 24-hour clock. */
	static final String TIME_OF_DAY = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

	private AvailabilityRequests() {
	}

	static TimeSlot slot(String startTime, String endTime) {
		LocalTime start = LocalTime.parse(startTime);
		LocalTime end = LocalTime.parse(endTime);
		if (!start.isBefore(end)) {
			throw new InvalidProviderRequestException("A slot's startTime is before its endTime");
		}
		return new TimeSlot(start, end);
	}

	record WeeklySlotInput(@NotNull DayOfWeek day, @NotNull @Pattern(regexp = TIME_OF_DAY) String startTime,
			@NotNull @Pattern(regexp = TIME_OF_DAY) String endTime) {

		WeeklySlot slot() {
			TimeSlot slot = AvailabilityRequests.slot(startTime, endTime);
			return new WeeklySlot(day, slot.startTime(), slot.endTime());
		}

	}

	record WeeklyPatternInput(@NotNull Long lockVersion, @NotNull @Size(max = 35) List<@Valid WeeklySlotInput> slots) {

		List<WeeklySlot> weeklySlots() {
			return slots.stream().map(WeeklySlotInput::slot).toList();
		}

	}

	record TimeSlotInput(@NotNull @Pattern(regexp = TIME_OF_DAY) String startTime,
			@NotNull @Pattern(regexp = TIME_OF_DAY) String endTime) {

		TimeSlot slot() {
			return AvailabilityRequests.slot(startTime, endTime);
		}

	}

	record AvailabilityExceptionInput(@NotNull Long lockVersion, @NotNull LocalDate date, @NotNull ExceptionKind kind,
			@Nullable @Size(min = 1, max = 5) List<@Valid TimeSlotInput> slots) {

		/** The slots, after the schema's rule: required for CHANGED_HOURS, not allowed for DAY_OFF. */
		List<TimeSlot> checkedSlots() {
			if ((kind == ExceptionKind.CHANGED_HOURS) != (slots != null)) {
				throw new InvalidProviderRequestException("slots is required for, and only for, CHANGED_HOURS");
			}
			return (slots == null) ? List.of() : slots.stream().map(TimeSlotInput::slot).toList();
		}

	}

	record LeaveRequestInput(@NotNull LocalDate startsOn, @NotNull LocalDate endsOn,
			@Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "LeaveRequestInput[...]";
		}

	}

	record LeaveDecisionInput(@NotNull Long lockVersion, @Nullable @Size(max = 500) String note,
			@Nullable @Size(max = 500) String messageToProvider) {

		@Override
		public String toString() {
			return "LeaveDecisionInput[lockVersion=" + lockVersion + "]";
		}

	}

	record LeaveDeclineInput(@NotNull Long lockVersion, @Nullable @Size(max = 500) String note,
			@NotNull @Size(min = 1, max = 500) String messageToProvider) {

		@Override
		public String toString() {
			return "LeaveDeclineInput[lockVersion=" + lockVersion + "]";
		}

	}

	/**
	 * provider.yaml MyProviderProfileChanges. A field left out is null and unchanged;
	 * {@code yearsOfExperience} and {@code homeLocation} sent as null are an empty {@link Optional}.
	 */
	record MyProviderProfileChanges(@NotNull Long lockVersion, @Nullable @Size(min = 1, max = 200) String fullName,
			@Nullable @Size(min = 1, max = 100) String firstName,
			@Nullable List<@Pattern(regexp = ProviderRequests.LANGUAGE_CODE) String> languages,
			@JsonDeserialize(using = ProviderRequests.RemovableInteger.class) @Nullable Optional<Integer> yearsOfExperience,
			@Nullable List<String> appliedCategoryCodes, @Nullable List<UUID> preferredZoneIds,
			@JsonDeserialize(using = ProviderRequests.RemovableGeoPoint.class) @Nullable Optional<GeoPointInput> homeLocation) {

		@Override
		public String toString() {
			return "MyProviderProfileChanges[...]";
		}

	}

}
