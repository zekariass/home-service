package com.homeservice.api.assignment.web;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.assignment.WorkSchedules;

import jakarta.servlet.http.HttpServletResponse;

/**
 * A provider's holds and commitments, day by day (assignment.yaml getAdminProviderWorkSchedule).
 * Sent with {@code Cache-Control: no-store}.
 */
@RestController
class AdminProviderScheduleController {

	private final WorkSchedules schedules;

	private final AssignmentCallers callers;

	AdminProviderScheduleController(WorkSchedules schedules, AssignmentCallers callers) {
		this.schedules = schedules;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/provider-schedules/{providerId}")
	WorkScheduleResponses.WorkSchedule getAdminProviderWorkSchedule(@PathVariable UUID providerId,
			@RequestParam(required = false) @Nullable LocalDate from,
			@RequestParam(required = false) @Nullable LocalDate to, HttpServletResponse response) {
		this.callers.staff(AssignmentCallers.VIEW_ASSIGNMENTS);
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return WorkScheduleResponses.WorkSchedule.from(this.schedules.schedule(providerId, from, to));
	}

}
