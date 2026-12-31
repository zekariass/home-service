package com.homeservice.api.booking.web;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.booking.RequestService;
import com.homeservice.api.booking.RequestStatus;
import com.homeservice.api.booking.RequestView;
import com.homeservice.api.booking.StaffAccess;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Staff review of requests in Admin, and staff acting on a customer's behalf (contract
 * booking.yaml, admin operations).
 */
@RestController
@RequestMapping("/api/v1/admin/requests")
class AdminRequestController {

	private final RequestService requests;

	private final BookingCallers callers;

	AdminRequestController(RequestService requests, BookingCallers callers) {
		this.requests = requests;
		this.callers = callers;
	}

	@GetMapping
	RequestResponses.AdminRequestPage listAdminRequests(@RequestParam(required = false) @Nullable List<RequestStatus> status,
			@RequestParam(required = false) @Nullable String serviceCode,
			@RequestParam(required = false) @Nullable String reference,
			@RequestParam(required = false) @Nullable UUID customerId,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		StaffAccess staff = this.callers.staff(BookingCallers.VIEW_REQUESTS);
		int offset = BookingCallers.offset(cursor);
		int size = BookingCallers.limit(limit);
		BookingCallers.Page<RequestView> page = BookingCallers.page(this.requests.queue(staff,
				(status != null) ? status : List.of(), serviceCode, reference, customerId, offset, size), offset, size);
		return new RequestResponses.AdminRequestPage(
				page.items().stream().map(RequestResponses.AdminRequestSummary::from).toList(), page.nextCursor());
	}

	@GetMapping("/{requestId}")
	RequestResponses.AdminRequest getAdminRequest(@PathVariable UUID requestId) {
		return RequestResponses.AdminRequest
			.from(this.requests.getForStaff(this.callers.staff(BookingCallers.VIEW_REQUESTS), requestId));
	}

	@PatchMapping("/{requestId}")
	RequestResponses.AdminRequest updateAdminRequest(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.AdminRequestChangesInput body) {
		return RequestResponses.AdminRequest.from(this.requests.updateForStaff(
				this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.toChanges(), body.reason()));
	}

	@PostMapping("/{requestId}/submission")
	RequestResponses.AdminRequest submitRequestOnBehalf(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.LockVersionInput body) {
		return RequestResponses.AdminRequest.from(this.requests
			.submitOnBehalf(this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.lockVersion()));
	}

	@PostMapping("/{requestId}/withdrawal")
	RequestResponses.AdminRequest withdrawRequestOnBehalf(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.ReasonInput body) {
		return RequestResponses.AdminRequest.from(this.requests.withdrawOnBehalf(
				this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.lockVersion(), body.reason()));
	}

	@PostMapping("/{requestId}/review")
	RequestResponses.AdminRequest startRequestReview(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.LockVersionInput body) {
		return RequestResponses.AdminRequest.from(this.requests
			.startReview(this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.lockVersion()));
	}

	@PostMapping("/{requestId}/clarification-request")
	RequestResponses.AdminRequest requestClarification(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.ClarificationRequestInput body) {
		return RequestResponses.AdminRequest.from(this.requests.requestClarification(
				this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.lockVersion(), body.message()));
	}

	@PostMapping("/{requestId}/decline")
	RequestResponses.AdminRequest declineRequest(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.ReasonInput body) {
		return RequestResponses.AdminRequest.from(this.requests
			.decline(this.callers.staff(BookingCallers.MANAGE_REQUESTS), requestId, body.lockVersion(), body.reason()));
	}

}
