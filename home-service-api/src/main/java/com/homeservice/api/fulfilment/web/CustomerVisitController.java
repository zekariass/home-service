package com.homeservice.api.fulfilment.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.fulfilment.CustomerVisitService;
import com.homeservice.api.fulfilment.RatingService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * The customer's side of the visit (fulfilment.yaml): the recipient's check-in code
 * ({@code getMyCheckInCode}), sent with {@code Cache-Control: no-store} because the body holds the
 * code, and the recipient's rating ({@code createMyVisitRating}, {@code getMyVisitRating}).
 */
@RestController
class CustomerVisitController {

	private final CustomerVisitService visits;

	private final RatingService ratings;

	private final FulfilmentCallers callers;

	CustomerVisitController(CustomerVisitService visits, RatingService ratings, FulfilmentCallers callers) {
		this.visits = visits;
		this.ratings = ratings;
		this.callers = callers;
	}

	@GetMapping("/api/v1/visits/{occurrenceId}/check-in-code")
	FulfilmentResponses.CustomerCheckInCodeResponse getMyCheckInCode(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		UUID customer = this.callers.customer();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return FulfilmentResponses.CustomerCheckInCodeResponse.from(this.visits.checkInCode(customer, occurrenceId));
	}

	@GetMapping("/api/v1/visits/{occurrenceId}/rating")
	FulfilmentResponses.CustomerRatingResponse getMyVisitRating(@PathVariable UUID occurrenceId) {
		UUID customer = this.callers.customer();
		return FulfilmentResponses.CustomerRatingResponse.from(this.ratings.mine(customer, occurrenceId));
	}

	@PostMapping("/api/v1/visits/{occurrenceId}/rating")
	@ResponseStatus(HttpStatus.CREATED)
	FulfilmentResponses.CustomerRatingResponse createMyVisitRating(@PathVariable UUID occurrenceId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@RequestBody FulfilmentRequests.CustomerRatingInput body, HttpServletRequest request) {
		UUID customer = this.callers.customer();
		String key = FulfilmentCallers.idempotencyKey(idempotencyKey);
		this.callers.valid(body);
		return FulfilmentResponses.CustomerRatingResponse.from(this.ratings.create(customer, occurrenceId,
				body.overall(), body.scores(), body.feedback(), key, request.getRequestURI()));
	}

	@GetMapping("/api/v1/visits/{occurrenceId}")
	FulfilmentResponses.CustomerVisitResponse getMyVisit(@PathVariable UUID occurrenceId, HttpServletResponse response) {
		UUID customer = this.callers.customer();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return FulfilmentResponses.CustomerVisitResponse.from(this.visits.visit(customer, occurrenceId));
	}

	@PutMapping("/api/v1/visits/{occurrenceId}/photo-consent")
	FulfilmentResponses.CompletionPhotoConsentResponse setMyCompletionPhotoConsent(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.PhotoConsentInput body) {
		UUID customer = this.callers.customer();
		return FulfilmentResponses.CompletionPhotoConsentResponse
			.from(this.visits.setPhotoConsent(customer, occurrenceId, body.granted()));
	}

	@GetMapping("/api/v1/visits/{occurrenceId}/completion")
	FulfilmentResponses.CustomerVisitCompletionResponse getMyVisitCompletion(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		UUID customer = this.callers.customer();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return FulfilmentResponses.CustomerVisitCompletionResponse.from(this.visits.completion(customer, occurrenceId));
	}

	@PostMapping("/api/v1/visits/{occurrenceId}/completion-confirmation")
	FulfilmentResponses.CustomerVisitResponse confirmMyVisitCompletion(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		UUID customer = this.callers.customer();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return FulfilmentResponses.CustomerVisitResponse.from(this.visits.confirmCompletion(customer, occurrenceId));
	}

}
