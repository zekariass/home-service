package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.ProviderHoldOwnerType;
import com.homeservice.api.assignment.TimeBlockKind;
import com.homeservice.api.assignment.WorkScheduleView;

/** The provider work schedule's response records (assignment.yaml AdminProviderWorkSchedule). */
final class WorkScheduleResponses {

	private WorkScheduleResponses() {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record WorkSchedule(UUID providerId, String timeZone, LocalDate from, LocalDate to, List<WorkDay> days) {

		static WorkSchedule from(WorkScheduleView view) {
			return new WorkSchedule(view.providerId(), view.timeZone().getId(), view.from(), view.to(),
					view.days().stream().map(WorkDay::from).toList());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record WorkDay(LocalDate date, int assignedMinutes, int maxAssignedMinutes, List<WorkBlock> blocks) {

		static WorkDay from(WorkScheduleView.Day day) {
			return new WorkDay(day.date(), day.assignedMinutes(), day.maxAssignedMinutes(),
					day.blocks().stream().map(WorkBlock::from).toList());
		}

	}

	/**
	 * One block. {@code occurrenceId}, {@code assignmentId}, {@code role} and {@code serviceCode}
	 * name an assignment's work, which P1.C1b adds; a hold of a booking offer version has none.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record WorkBlock(TimeBlockKind kind, Instant startsAt, Instant endsAt, Instant blockedUntil,
			@Nullable UUID occurrenceId, @Nullable UUID assignmentId, @Nullable AssignmentRole role,
			@Nullable String serviceCode, @Nullable UUID holdId, @Nullable ProviderHoldOwnerType holdOwnerType,
			@Nullable UUID holdOwnerId, @Nullable Instant expiresAt) {

		static WorkBlock from(WorkScheduleView.Block block) {
			return new WorkBlock(block.kind(), block.startsAt(), block.endsAt(), block.blockedUntil(), null, null, null,
					null, block.holdId(), block.holdOwnerType(), block.holdOwnerId(), block.expiresAt());
		}

	}

}
