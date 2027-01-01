package com.homeservice.api.markets;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The problems of market set-up and go-live (markets.yaml MarketSetupConflict, GoLiveConflict,
 * GoLiveForbidden, MarketSetupInvalidInput), answered as RFC 9457 problems by the shared exception
 * handler. {@link #securityEvent()} marks the refusals that are audited in a transaction of their
 * own (GO-LIVE, AUDIT).
 */
public class MarketSetupException extends ErrorResponseException {

	private static final String URN = "urn:home-service:problem:";

	public static final String OWNER_ONLY = URN + "go-live-owner-only";

	public static final String OWN_REQUEST = URN + "go-live-own-request";

	private final boolean securityEvent;

	private MarketSetupException(HttpStatus status, ProblemDetail problem, boolean securityEvent) {
		super(status, problem, null);
		this.securityEvent = securityEvent;
	}

	private static MarketSetupException of(HttpStatus status, String type, String title, String detail) {
		return of(status, type, title, detail, false);
	}

	private static MarketSetupException of(HttpStatus status, String type, String title, String detail,
			boolean securityEvent) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(URI.create(type));
		problem.setTitle(title);
		return new MarketSetupException(status, problem, securityEvent);
	}

	/** Whether this refusal is a security event, audited after its transaction rolled back. */
	public boolean securityEvent() {
		return this.securityEvent;
	}

	/** The problem type, for the audit of a refusal. */
	public String problemType() {
		return String.valueOf(getBody().getType());
	}

	/** 403 without a type: the caller lacks the operation's permission in the market. */
	public static MarketSetupException permissionDenied() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
				"The signed-in user does not have the permission for this action in this market.");
		problem.setTitle("Forbidden");
		return new MarketSetupException(HttpStatus.FORBIDDEN, problem, false);
	}

	public static MarketSetupException ownerOnly() {
		return of(HttpStatus.FORBIDDEN, OWNER_ONLY, "Owner only", "Only the owner's account can decide a go-live request.",
				true);
	}

	public static MarketSetupException ownRequest() {
		return of(HttpStatus.FORBIDDEN, OWN_REQUEST, "Own request",
				"A go-live request must come from a super admin other than the owner.", true);
	}

	public static MarketSetupException marketStateConflict(String detail) {
		return of(HttpStatus.CONFLICT, URN + "market-state-conflict", "Not allowed in the market's status", detail);
	}

	public static MarketSetupException goLiveRequestPending() {
		return of(HttpStatus.CONFLICT, URN + "go-live-request-pending", "Go-live already requested",
				"This market already has a go-live request awaiting the owner's decision.");
	}

	public static MarketSetupException goLiveRequestStateConflict() {
		return of(HttpStatus.CONFLICT, URN + "go-live-request-state-conflict", "Request already decided",
				"The go-live request is no longer pending.");
	}

	public static MarketSetupException goLiveRequestStale() {
		return of(HttpStatus.CONFLICT, URN + "go-live-request-stale", "Market Pack changed",
				"The Market Pack changed since this request was made. Withdraw it and request again.");
	}

	public static MarketSetupException concurrentChange() {
		return of(HttpStatus.CONFLICT, URN + "concurrent-change", "Concurrent change",
				"The record was changed by another request while this one was being handled. Reload it and retry.");
	}

	/** 409: the version's status does not allow this; retrying does not help. */
	public static MarketSetupException configVersionStateConflict(String detail) {
		return of(HttpStatus.CONFLICT, URN + "config-version-state-conflict", "Not allowed in the current status", detail);
	}

	/** 409: the section already has an open version (a draft or one awaiting approval). */
	public static MarketSetupException configVersionConflict() {
		return of(HttpStatus.CONFLICT, URN + "config-version-conflict", "Another version is open",
				"This configuration already has an open version. Finish or discard it first.");
	}

	/** 409: the section needs a checker's approval now; submit the version instead. */
	public static MarketSetupException configApprovalRequired() {
		return of(HttpStatus.CONFLICT, URN + "config-approval-required", "Approval required",
				"Changes to this section of a live market need a checker's approval. Submit the version.");
	}

	public static MarketSetupException marketPackIncomplete(List<MarketPackItem> items) {
		MarketSetupException exception = of(HttpStatus.CONFLICT, URN + "market-pack-incomplete", "Market Pack incomplete",
				"Some Market Pack items are not done. Finish them and try again.");
		exception.getBody().setProperty("items", items.stream().map(Enum::name).toList());
		return exception;
	}

	public static MarketSetupException idempotencyKeyReused() {
		return of(HttpStatus.UNPROCESSABLE_CONTENT, URN + "idempotency-key-reused", "Idempotency key reused",
				"This Idempotency-Key was used for another request.");
	}

	/** 422 with what is wrong, each with its JSON pointer and code (booking's InvalidInputProblem). */
	public static MarketSetupException invalid(String detail, List<InputError> errors) {
		if (errors.isEmpty()) {
			throw new IllegalArgumentException("An invalid input has at least one error");
		}
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, detail);
		problem.setTitle("Unprocessable Content");
		problem.setProperty("errors",
				errors.stream().map(error -> Map.of("pointer", error.pointer(), "code", error.code())).toList());
		return new MarketSetupException(HttpStatus.UNPROCESSABLE_CONTENT, problem, false);
	}

	public static MarketSetupException invalid(String detail, String pointer, String code) {
		return invalid(detail, List.of(new InputError(pointer, code)));
	}

	/** 404 for a market, item or go-live request that does not exist in this cell. */
	public static MarketSetupException notFound(String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail);
		problem.setTitle("Not Found");
		return new MarketSetupException(HttpStatus.NOT_FOUND, problem, false);
	}

	@Override
	public String getMessage() {
		return getBody().getType() + ": " + getBody().getDetail();
	}

	public record InputError(String pointer, String code) {

	}

}
