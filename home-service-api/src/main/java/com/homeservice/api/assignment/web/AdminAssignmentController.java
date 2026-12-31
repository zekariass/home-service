package com.homeservice.api.assignment.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.assignment.AssignmentService;
import com.homeservice.api.assignment.AssignmentView;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Staff's assignments (assignment.yaml STATUS DOMAINS, JOB OFFERS, OVERRIDES AND MAKER-CHECKER):
 * creating one, sending its offer, recording the provider's answer, withdrawing and releasing. The
 * pay is left out without {@code assignment.view-provider-pay} (Q19); every answer is sent with
 * {@code Cache-Control: no-store}.
 */
@RestController
class AdminAssignmentController {

	private final AssignmentService assignments;

	private final AssignmentCallers callers;

	private final CurrencyDefinitions currencies;

	AdminAssignmentController(AssignmentService assignments, AssignmentCallers callers,
			CurrencyDefinitions currencies) {
		this.assignments = assignments;
		this.callers = callers;
		this.currencies = currencies;
	}

	@PostMapping("/api/v1/admin/occurrence-staffing/{occurrenceId}/assignments")
	@ResponseStatus(HttpStatus.CREATED)
	AssignmentResponses.AssignmentResponse createAdminAssignment(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AssignmentRequests.AssignmentInput body, HttpServletRequest request,
			HttpServletResponse response) {
		UUID staff = this.callers.staff(AssignmentCallers.MANAGE_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.VIEW_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.SEARCH_CANDIDATES);
		String key = AssignmentRequests.idempotencyKey(idempotencyKey);
		if (body.override() != null) {
			this.callers.require(AssignmentCallers.OVERRIDE_RECOMMENDATIONS);
		}
		return answer(this.assignments.create(body.toNew(occurrenceId), staff, key, request.getRequestURI()), response);
	}

	@GetMapping("/api/v1/admin/assignments/{assignmentId}")
	AssignmentResponses.AssignmentResponse getAdminAssignment(@PathVariable UUID assignmentId,
			HttpServletResponse response) {
		this.callers.staff(AssignmentCallers.VIEW_ASSIGNMENTS);
		return answer(this.assignments.get(assignmentId), response);
	}

	@PostMapping("/api/v1/admin/assignments/{assignmentId}/offer")
	AssignmentResponses.AssignmentResponse offerAdminAssignment(@PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentRequests.OfferInput body, HttpServletResponse response) {
		UUID staff = manager();
		return answer(this.assignments.offer(assignmentId, body.lockVersion(), Boolean.TRUE.equals(body.alsoSms()),
				staff), response);
	}

	@PostMapping("/api/v1/admin/assignments/{assignmentId}/response")
	AssignmentResponses.AssignmentResponse recordAdminAssignmentResponse(@PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentRequests.ResponseInput body, HttpServletResponse response) {
		UUID staff = manager();
		return answer(this.assignments.recordResponse(assignmentId, body.toAnswer(), staff), response);
	}

	@PostMapping("/api/v1/admin/assignments/{assignmentId}/cancellation")
	AssignmentResponses.AssignmentResponse cancelAdminAssignment(@PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentRequests.EndInput body, HttpServletResponse response) {
		UUID staff = manager();
		return answer(this.assignments.cancel(assignmentId, body.toEnding(), staff), response);
	}

	@PostMapping("/api/v1/admin/assignments/{assignmentId}/release")
	AssignmentResponses.AssignmentResponse releaseAdminAssignment(@PathVariable UUID assignmentId,
			@Valid @RequestBody AssignmentRequests.EndInput body, HttpServletResponse response) {
		UUID staff = manager();
		return answer(this.assignments.release(assignmentId, body.toEnding(), staff), response);
	}

	@PostMapping("/api/v1/admin/assignments/{assignmentId}/replacement")
	@ResponseStatus(HttpStatus.CREATED)
	AssignmentResponses.AssignmentResponse replaceAdminAssignment(@PathVariable UUID assignmentId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AssignmentRequests.ReplacementInput body, HttpServletRequest request,
			HttpServletResponse response) {
		UUID staff = this.callers.staff(AssignmentCallers.MANAGE_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.VIEW_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.SEARCH_CANDIDATES);
		String key = AssignmentRequests.idempotencyKey(idempotencyKey);
		if (body.override() != null) {
			this.callers.require(AssignmentCallers.OVERRIDE_RECOMMENDATIONS);
		}
		return answer(this.assignments.replace(assignmentId, body.toReplacement(), staff, key, request.getRequestURI()),
				response);
	}

	private UUID manager() {
		UUID staff = this.callers.staff(AssignmentCallers.MANAGE_ASSIGNMENTS);
		this.callers.require(AssignmentCallers.VIEW_ASSIGNMENTS);
		return staff;
	}

	private AssignmentResponses.AssignmentResponse answer(AssignmentView view, HttpServletResponse response) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return AssignmentResponses.AssignmentResponse.from(view, this.callers.has(AssignmentCallers.VIEW_PROVIDER_PAY),
				this.currencies);
	}

}
