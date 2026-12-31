package com.homeservice.api.fulfilment.web;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.fulfilment.CustomerVisitService;

import jakarta.servlet.http.HttpServletResponse;

/**
 * The recipient customer's check-in code (fulfilment.yaml {@code getMyCheckInCode}), sent with
 * {@code Cache-Control: no-store} because the body holds the code.
 */
@RestController
class CustomerVisitController {

	private final CustomerVisitService visits;

	private final FulfilmentCallers callers;

	CustomerVisitController(CustomerVisitService visits, FulfilmentCallers callers) {
		this.visits = visits;
		this.callers = callers;
	}

	@GetMapping("/api/v1/visits/{occurrenceId}/check-in-code")
	FulfilmentResponses.CustomerCheckInCodeResponse getMyCheckInCode(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		UUID customer = this.callers.customer();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return FulfilmentResponses.CustomerCheckInCodeResponse.from(this.visits.checkInCode(customer, occurrenceId));
	}

}
