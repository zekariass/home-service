package com.homeservice.api.provider.web;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.provider.LeaveRequestStatus;
import com.homeservice.api.provider.ProviderAvailabilityService;
import com.homeservice.api.provider.ProviderLeaveService;
import com.homeservice.api.provider.web.AvailabilityRequests.AvailabilityExceptionInput;
import com.homeservice.api.provider.web.AvailabilityRequests.LeaveDecisionInput;
import com.homeservice.api.provider.web.AvailabilityRequests.LeaveDeclineInput;
import com.homeservice.api.provider.web.AvailabilityRequests.LeaveRequestInput;
import com.homeservice.api.provider.web.AvailabilityRequests.WeeklyPatternInput;
import com.homeservice.api.provider.web.AvailabilityResponses.AdminLeaveRequestPageResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.AdminLeaveRequestResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.AdminProviderAvailabilityResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.AvailabilityCalendarResponse;
import com.homeservice.api.provider.web.StaffAccess.Caller;

/**
 * Staff operations on providers' availability and leave in the market of the {@code X-Market}
 * header (contract {@code provider.yaml}, P1.B1b): reads need {@code provider.view-providers},
 * changes {@code provider.manage-providers}.
 */
@RestController
@RequestMapping("/api/v1/admin")
class AdminProviderAvailabilityController {

	private final ProviderAvailabilityService availability;

	private final ProviderLeaveService leave;

	private final StaffAccess staff;

	AdminProviderAvailabilityController(ProviderAvailabilityService availability, ProviderLeaveService leave,
			StaffAccess staff) {
		this.availability = availability;
		this.leave = leave;
		this.staff = staff;
	}

	@GetMapping("/providers/{providerId}/availability")
	AdminProviderAvailabilityResponse getProviderAvailability(@PathVariable UUID providerId) {
		this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminProviderAvailabilityResponse.from(this.availability.get(providerId));
	}

	@PutMapping("/providers/{providerId}/availability/weekly-pattern")
	AdminProviderAvailabilityResponse replaceProviderWeeklyAvailability(@PathVariable UUID providerId,
			@Valid @RequestBody WeeklyPatternInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminProviderAvailabilityResponse.from(this.availability.replaceWeeklyPattern(providerId,
				body.lockVersion(), body.weeklySlots(), caller.actor()));
	}

	@PostMapping("/providers/{providerId}/availability/exceptions")
	@ResponseStatus(HttpStatus.CREATED)
	AdminProviderAvailabilityResponse createProviderAvailabilityException(@PathVariable UUID providerId,
			@Valid @RequestBody AvailabilityExceptionInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminProviderAvailabilityResponse.from(this.availability.addException(providerId, body.lockVersion(),
				body.date(), body.kind(), body.checkedSlots(), caller.actor()));
	}

	@DeleteMapping("/providers/{providerId}/availability/exceptions/{exceptionId}")
	AdminProviderAvailabilityResponse deleteProviderAvailabilityException(@PathVariable UUID providerId,
			@PathVariable UUID exceptionId, @RequestParam long lockVersion) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminProviderAvailabilityResponse
			.from(this.availability.removeException(providerId, exceptionId, lockVersion, caller.actor()));
	}

	@GetMapping("/providers/{providerId}/availability/calendar")
	AvailabilityCalendarResponse getProviderAvailabilityCalendar(@PathVariable UUID providerId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		this.staff.require(StaffAccess.VIEW_PROVIDERS);
		if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= ProviderAvailabilityService.MAX_CALENDAR_DAYS) {
			throw new InvalidProviderRequestException(
					"to is from to " + (ProviderAvailabilityService.MAX_CALENDAR_DAYS - 1) + " days after from");
		}
		return AvailabilityCalendarResponse.from(this.availability.calendar(providerId, from, to));
	}

	@GetMapping("/providers/{providerId}/leave-requests")
	AdminLeaveRequestPageResponse listProviderLeaveRequests(@PathVariable UUID providerId,
			@RequestParam(required = false) @Nullable List<LeaveRequestStatus> status,
			@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor) {
		this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminLeaveRequestPageResponse
			.from(this.leave.listForProvider(providerId, status, cursor, AdminProviderController.limit(limit)));
	}

	@PostMapping("/providers/{providerId}/leave-requests")
	@ResponseStatus(HttpStatus.CREATED)
	AdminLeaveRequestResponse createProviderLeaveRequest(@PathVariable UUID providerId,
			@Valid @RequestBody LeaveRequestInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminLeaveRequestResponse
			.from(this.leave.create(providerId, body.startsOn(), body.endsOn(), body.note(), caller.actor()));
	}

	@GetMapping("/provider-leave-requests")
	AdminLeaveRequestPageResponse listAdminLeaveRequests(
			@RequestParam(required = false) @Nullable List<LeaveRequestStatus> status,
			@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor) {
		this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminLeaveRequestPageResponse
			.from(this.leave.queue(status, cursor, AdminProviderController.limit(limit)));
	}

	@PostMapping("/provider-leave-requests/{leaveRequestId}/approval")
	AdminLeaveRequestResponse approveLeaveRequest(@PathVariable UUID leaveRequestId,
			@Valid @RequestBody LeaveDecisionInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminLeaveRequestResponse.from(this.leave.approve(leaveRequestId, body.lockVersion(), body.note(),
				body.messageToProvider(), caller.actor()));
	}

	@PostMapping("/provider-leave-requests/{leaveRequestId}/decline")
	AdminLeaveRequestResponse declineLeaveRequest(@PathVariable UUID leaveRequestId,
			@Valid @RequestBody LeaveDeclineInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminLeaveRequestResponse.from(this.leave.decline(leaveRequestId, body.lockVersion(), body.note(),
				body.messageToProvider(), caller.actor()));
	}

	@PostMapping("/provider-leave-requests/{leaveRequestId}/cancellation")
	AdminLeaveRequestResponse cancelProviderLeaveRequest(@PathVariable UUID leaveRequestId,
			@Valid @RequestBody LeaveDecisionInput body) {
		Caller caller = this.staff.require(StaffAccess.MANAGE_PROVIDERS);
		return AdminLeaveRequestResponse.from(this.leave.cancel(leaveRequestId, body.lockVersion(), body.note(),
				body.messageToProvider(), caller.actor()));
	}

}
