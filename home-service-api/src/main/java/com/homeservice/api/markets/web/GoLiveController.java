package com.homeservice.api.markets.web;

import java.util.UUID;

import com.homeservice.api.markets.GoLiveService;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveApprovalInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveDecisionInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRejectionInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRequestInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRequestWithdrawalInput;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminGoLiveRequestResponse;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Go-live requests (markets.yaml, GO-LIVE; Plan D16): a super admin requests or withdraws, only
 * the owner account decides. The service checks who may do what; this controller checks the
 * request's shape.
 */
@RestController
class GoLiveController {

	private static final String FINGERPRINT = "[0-9a-f]{64}";

	private final GoLiveService goLive;

	private final MarketSetupCallers callers;

	GoLiveController(GoLiveService goLive, MarketSetupCallers callers) {
		this.goLive = goLive;
		this.callers = callers;
	}

	@PostMapping("/api/v1/admin/markets/{code}/go-live-requests")
	@ResponseStatus(HttpStatus.CREATED)
	AdminGoLiveRequestResponse request(@PathVariable String code,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminGoLiveRequestInput body) {
		var call = this.callers.call(idempotencyKey, "POST /api/v1/admin/markets/" + code + "/go-live-requests", body);
		String note = MarketSetupCallers.optionalText(body.note(), 500);
		return this.callers.inMarket(code, () -> read(this.goLive.requestGoLive(note, call)));
	}

	@GetMapping("/api/v1/admin/markets/{code}/go-live-requests/{requestId}")
	AdminGoLiveRequestResponse get(@PathVariable String code, @PathVariable UUID requestId) {
		return this.callers.inMarket(code, () -> read(requestId));
	}

	@PostMapping("/api/v1/admin/markets/{code}/go-live-requests/{requestId}/withdrawal")
	AdminGoLiveRequestResponse withdraw(@PathVariable String code, @PathVariable UUID requestId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminGoLiveRequestWithdrawalInput body) {
		var call = this.callers.call(idempotencyKey,
				"POST /api/v1/admin/markets/" + code + "/go-live-requests/" + requestId + "/withdrawal", body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String reason = MarketSetupCallers.text(body.reason(), 500);
		return this.callers.inMarket(code, () -> read(this.goLive.withdraw(requestId, lockVersion, reason, call)));
	}

	@PostMapping("/api/v1/admin/markets/{code}/go-live-requests/{requestId}/decision")
	AdminGoLiveRequestResponse decide(@PathVariable String code, @PathVariable UUID requestId,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminGoLiveDecisionInput body) {
		var call = this.callers.call(idempotencyKey,
				"POST /api/v1/admin/markets/" + code + "/go-live-requests/" + requestId + "/decision", body);
		MarketSetupCallers.lockVersion(body.toDecision().lockVersion());
		switch (body) {
			case AdminGoLiveApprovalInput approval -> {
				if (!approval.reviewedFingerprint().matches(FINGERPRINT)) {
					throw new BadMarketSetupRequestException();
				}
				MarketSetupCallers.optionalText(approval.reason(), 500);
			}
			case AdminGoLiveRejectionInput rejection -> MarketSetupCallers.text(rejection.reason(), 500);
		}
		return this.callers.inMarket(code, () -> read(this.goLive.decide(requestId, body.toDecision(), call)));
	}

	private AdminGoLiveRequestResponse read(UUID requestId) {
		return AdminGoLiveRequestResponse.from(this.goLive.request(requestId));
	}

}
