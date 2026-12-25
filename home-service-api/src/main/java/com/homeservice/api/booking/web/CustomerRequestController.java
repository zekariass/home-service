package com.homeservice.api.booking.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.booking.RequestService;
import com.homeservice.api.booking.RequestView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** A customer's own service requests (contract booking.yaml, customer operations). */
@RestController
@RequestMapping("/api/v1/requests")
class CustomerRequestController {

	private final RequestService requests;

	private final BookingCallers callers;

	CustomerRequestController(RequestService requests, BookingCallers callers) {
		this.requests = requests;
		this.callers = callers;
	}

	@GetMapping
	RequestResponses.CustomerRequestPage listMyRequests(@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		UUID customerId = this.callers.customer();
		int offset = BookingCallers.offset(cursor);
		int size = BookingCallers.limit(limit);
		BookingCallers.Page<RequestView> page = BookingCallers.page(this.requests.listOwn(customerId, offset, size),
				offset, size);
		return new RequestResponses.CustomerRequestPage(
				page.items().stream().map(RequestResponses.CustomerRequestSummary::from).toList(), page.nextCursor());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	RequestResponses.CustomerRequest createMyRequest(@Valid @RequestBody BookingRequests.RequestInput body) {
		return RequestResponses.CustomerRequest
			.from(this.requests.create(this.callers.customer(), body.serviceCode(), body.toDetails()));
	}

	@GetMapping("/{requestId}")
	RequestResponses.CustomerRequest getMyRequest(@PathVariable UUID requestId) {
		return RequestResponses.CustomerRequest.from(this.requests.getOwn(this.callers.customer(), requestId));
	}

	@PatchMapping("/{requestId}")
	RequestResponses.CustomerRequest updateMyRequest(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.RequestChangesInput body) {
		return RequestResponses.CustomerRequest
			.from(this.requests.update(this.callers.customer(), requestId, body.toChanges()));
	}

	@PostMapping("/{requestId}/submission")
	RequestResponses.CustomerRequest submitMyRequest(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.LockVersionInput body) {
		return RequestResponses.CustomerRequest
			.from(this.requests.submit(this.callers.customer(), requestId, body.lockVersion()));
	}

	@PostMapping("/{requestId}/clarification-response")
	RequestResponses.CustomerRequest respondToClarification(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.ClarificationResponseInput body) {
		return RequestResponses.CustomerRequest.from(this.requests.respondToClarification(this.callers.customer(),
				requestId, body.lockVersion(), body.message()));
	}

	@PostMapping("/{requestId}/withdrawal")
	RequestResponses.CustomerRequest withdrawMyRequest(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.WithdrawalInput body) {
		return RequestResponses.CustomerRequest.from(
				this.requests.withdraw(this.callers.customer(), requestId, body.lockVersion(), body.reason()));
	}

}
