package com.homeservice.api.fulfilment.web;

import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.fulfilment.ProviderVisitService;
import com.homeservice.api.fulfilment.RatingService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The signed-in provider's visit day (fulfilment.yaml, {@code /api/v1/provider/visits}). Every step
 * checks the caller first (404 without an ACCEPTED assignment, 403 {@code not-visit-lead} for a
 * helper), then the Idempotency-Key and the body's limits, then the state (the order of checks in
 * the contract). The body's JSON itself is read before the method runs, so malformed JSON is a 400
 * before these.
 */
@RestController
class ProviderVisitController {

	private final ProviderVisitService visits;

	private final RatingService ratings;

	private final FulfilmentCallers callers;

	ProviderVisitController(ProviderVisitService visits, RatingService ratings, FulfilmentCallers callers) {
		this.visits = visits;
		this.ratings = ratings;
		this.callers = callers;
	}

	@GetMapping("/api/v1/provider/rating-summary")
	FulfilmentResponses.MyProviderRatingSummaryResponse getMyProviderRatingSummary() {
		return FulfilmentResponses.MyProviderRatingSummaryResponse.from(this.ratings.summary(this.callers.provider()));
	}

	@GetMapping("/api/v1/provider/visits")
	FulfilmentResponses.MyProviderVisitListResponse listMyProviderVisits(
			@RequestParam(required = false) @Nullable LocalDate date) {
		return FulfilmentResponses.MyProviderVisitListResponse.from(this.visits.list(this.callers.provider(), date));
	}

	@GetMapping("/api/v1/provider/visits/{occurrenceId}")
	FulfilmentResponses.MyProviderVisitResponse getMyProviderVisit(@PathVariable UUID occurrenceId) {
		return FulfilmentResponses.MyProviderVisitResponse.from(this.visits.get(this.callers.provider(), occurrenceId));
	}

	@PostMapping("/api/v1/provider/visits/{occurrenceId}/departure")
	FulfilmentResponses.MyProviderVisitResponse departForMyVisit(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.ActionInput body, HttpServletRequest request) {
		UUID account = lead(occurrenceId);
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.MyProviderVisitResponse
			.from(this.visits.depart(account, occurrenceId, body.recordedAt(), key, request.getRequestURI()));
	}

	@PostMapping("/api/v1/provider/visits/{occurrenceId}/check-in")
	FulfilmentResponses.MyProviderVisitResponse checkInToMyVisit(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.CheckInInput body, HttpServletRequest request) {
		UUID account = lead(occurrenceId);
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.MyProviderVisitResponse
			.from(this.visits.checkIn(account, occurrenceId, body.toCheckIn(), key, request.getRequestURI()));
	}

	@PostMapping("/api/v1/provider/visits/{occurrenceId}/start")
	FulfilmentResponses.MyProviderVisitResponse startMyVisit(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.ActionInput body, HttpServletRequest request) {
		UUID account = lead(occurrenceId);
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.MyProviderVisitResponse
			.from(this.visits.start(account, occurrenceId, body.recordedAt(), key, request.getRequestURI()));
	}

	@PostMapping("/api/v1/provider/visits/{occurrenceId}/completion")
	FulfilmentResponses.MyProviderVisitResponse completeMyVisit(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.CompletionInput body, HttpServletRequest request) {
		UUID account = lead(occurrenceId);
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.MyProviderVisitResponse.from(this.visits.complete(account, occurrenceId,
				body.photos(), body.noteForCustomer(), body.recordedAt(), key, request.getRequestURI()));
	}

	@PostMapping("/api/v1/provider/visits/{occurrenceId}/no-access-report")
	FulfilmentResponses.MyProviderVisitResponse reportMyVisitNoAccess(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.NoAccessReportInput body, HttpServletRequest request) {
		UUID account = lead(occurrenceId);
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.MyProviderVisitResponse.from(this.visits.reportNoAccess(account, occurrenceId,
				body.reason(), body.fix(), body.note(), body.recordedAt(), key, request.getRequestURI()));
	}

	/** The provider's account, once they are known to be the visit's lead. */
	private UUID lead(UUID occurrenceId) {
		UUID account = this.callers.provider();
		this.visits.requireLead(account, occurrenceId);
		return account;
	}

}
