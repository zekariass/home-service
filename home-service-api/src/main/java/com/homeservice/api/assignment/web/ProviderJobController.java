package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.homeservice.api.assignment.JobDeclineReasonCode;
import com.homeservice.api.assignment.JobWithdrawalReasonCode;
import com.homeservice.api.assignment.ProviderJobService;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * The provider app's job offers and jobs (assignment.yaml JOB OFFERS, CUSTOMER DATA IN OFFERS AND
 * JOBS): listing and answering offers, the accepted jobs with their released details, and
 * withdrawing. Providers only: a customer or staff token is answered with 403. The provider is the
 * record linked to the signed-in account; the market is the account's, entered by the identity
 * module's market filter. Every answer is sent with {@code Cache-Control: no-store}.
 */
@RestController
@RequestMapping("/api/v1/provider")
class ProviderJobController {

	private final ProviderJobService jobs;

	private final CurrencyDefinitions currencies;

	ProviderJobController(ProviderJobService jobs, CurrencyDefinitions currencies) {
		this.jobs = jobs;
		this.currencies = currencies;
	}

	/** The signed-in provider's account ID. */
	private static UUID account() {
		AuthenticatedUser user = CurrentUser.require();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	@GetMapping("/job-offers")
	ProviderJobResponses.MyJobOfferListResponse listMyJobOffers(HttpServletResponse response) {
		UUID account = account();
		noStore(response);
		return new ProviderJobResponses.MyJobOfferListResponse(this.jobs.offers(account)
			.stream()
			.map(offer -> ProviderJobResponses.MyJobOfferResponse.from(offer, this.currencies))
			.toList());
	}

	@GetMapping("/job-offers/{assignmentId}")
	ProviderJobResponses.MyJobOfferResponse getMyJobOffer(@PathVariable UUID assignmentId,
			HttpServletResponse response) {
		UUID account = account();
		noStore(response);
		return ProviderJobResponses.MyJobOfferResponse.from(this.jobs.offer(account, assignmentId), this.currencies);
	}

	@PostMapping("/job-offers/{assignmentId}/acceptance")
	ProviderJobResponses.MyJobResponse acceptMyJobOffer(@PathVariable UUID assignmentId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody MyJobOfferAcceptanceInput body, HttpServletRequest request, HttpServletResponse response) {
		UUID account = account();
		String key = AssignmentRequests.idempotencyKey(idempotencyKey);
		noStore(response);
		return ProviderJobResponses.MyJobResponse.from(
				this.jobs.accept(account, assignmentId, body.recordedAt(), key, request.getRequestURI()),
				this.currencies);
	}

	@PostMapping("/job-offers/{assignmentId}/decline")
	ProviderJobResponses.MyJobOfferResponse declineMyJobOffer(@PathVariable UUID assignmentId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody MyJobOfferDeclineInput body, HttpServletRequest request, HttpServletResponse response) {
		UUID account = account();
		String key = AssignmentRequests.idempotencyKey(idempotencyKey);
		noStore(response);
		return ProviderJobResponses.MyJobOfferResponse.from(this.jobs.decline(account, assignmentId, body.reasonCode(),
				body.recordedAt(), key, request.getRequestURI()), this.currencies);
	}

	@GetMapping("/jobs")
	ProviderJobResponses.MyJobListResponse listMyJobs(@RequestParam(required = false) @Nullable LocalDate from,
			@RequestParam(required = false) @Nullable LocalDate to, HttpServletResponse response) {
		UUID account = account();
		noStore(response);
		return new ProviderJobResponses.MyJobListResponse(this.jobs.jobs(account, from, to)
			.stream()
			.map(job -> ProviderJobResponses.MyJobResponse.from(job, this.currencies))
			.toList());
	}

	@GetMapping("/jobs/{assignmentId}")
	ProviderJobResponses.MyJobResponse getMyJob(@PathVariable UUID assignmentId, HttpServletResponse response) {
		UUID account = account();
		noStore(response);
		return ProviderJobResponses.MyJobResponse.from(this.jobs.job(account, assignmentId), this.currencies);
	}

	@PostMapping("/jobs/{assignmentId}/withdrawal")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void withdrawFromMyJob(@PathVariable UUID assignmentId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody MyJobWithdrawalInput body, HttpServletRequest request) {
		UUID account = account();
		String key = AssignmentRequests.idempotencyKey(idempotencyKey);
		this.jobs.withdraw(account, assignmentId, body.reasonCode(), body.recordedAt(), key, request.getRequestURI());
	}

	private static void noStore(HttpServletResponse response) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
	}

	/**
	 * Refuses a field the body's schema does not have ({@code additionalProperties: false}), as the
	 * staff bodies do ({@link AssignmentRequests}).
	 */
	private static void refuseUnknown() {
		throw new InvalidSearchRequestException();
	}

	/** Contract schema {@code MyJobOfferAcceptanceInput}. */
	record MyJobOfferAcceptanceInput(@Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code MyJobOfferDeclineInput}. */
	record MyJobOfferDeclineInput(@Nullable JobDeclineReasonCode reasonCode, @Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code MyJobWithdrawalInput}. */
	record MyJobWithdrawalInput(@NotNull JobWithdrawalReasonCode reasonCode, @Nullable Instant recordedAt) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

}
