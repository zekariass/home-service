package com.homeservice.api.assignment.web;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.assignment.StaffingService;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/** Staff's view of an occurrence's staffing and its team slots (assignment.yaml RECORDS, TEAM SLOTS). */
@RestController
class AdminStaffingController {

	private final StaffingService staffing;

	private final AssignmentCallers callers;

	AdminStaffingController(StaffingService staffing, AssignmentCallers callers) {
		this.staffing = staffing;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/occurrence-staffing/{occurrenceId}")
	AssignmentResponses.StaffingResponse getAdminOccurrenceStaffing(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		this.callers.staff(AssignmentCallers.VIEW_ASSIGNMENTS);
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return AssignmentResponses.StaffingResponse.from(this.staffing.get(occurrenceId),
				this.callers.has(AssignmentCallers.VIEW_REQUESTS));
	}

	@PutMapping("/api/v1/admin/occurrence-staffing/{occurrenceId}/slots")
	AssignmentResponses.StaffingResponse replaceAdminStaffingSlots(@PathVariable UUID occurrenceId,
			@Valid @RequestBody AssignmentRequests.SlotsInput body, HttpServletResponse response) {
		UUID staff = this.callers.staff(AssignmentCallers.MANAGE_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.VIEW_ASSIGNMENTS);
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return AssignmentResponses.StaffingResponse.from(
				this.staffing.replaceSlots(occurrenceId, body.toChange(), staff),
				this.callers.has(AssignmentCallers.VIEW_REQUESTS));
	}

}
