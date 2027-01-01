package com.homeservice.api.markets.web;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import com.homeservice.api.markets.GoLiveRequestView;
import com.homeservice.api.markets.GoLiveService;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveApprovalInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveDecisionInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRejectionInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRequestInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminGoLiveRequestWithdrawalInput;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminGoLiveRequestListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminGoLiveRequestResponse;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Go-live requests (markets.yaml, GO-LIVE; Plan D16): a super admin requests or withdraws, only
 * the owner account decides; the list across the markets of this cell is how the owner finds what to
 * decide. The service checks who may do what; this controller checks the
 * request's shape.
 */
@RestController
class GoLiveController {

	private static final String FINGERPRINT = "[0-9a-f]{64}";

	/** The contract's page size (booking.yaml Limit): 50 by default, at most 100. */
	private static final int DEFAULT_LIMIT = 50;

	private static final int MAX_LIMIT = 100;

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

	@GetMapping("/api/v1/admin/go-live-requests")
	AdminGoLiveRequestListResponse requests(@RequestParam(required = false) GoLiveRequestView.@Nullable Status status,
			@RequestParam(required = false) @Nullable String market,
			@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor) {
		if (market != null && !market.matches("[A-Z]{2}")) {
			throw new BadMarketSetupRequestException();
		}
		int size = (limit != null) ? limit : DEFAULT_LIMIT;
		if (size < 1 || size > MAX_LIMIT) {
			throw new BadMarketSetupRequestException();
		}
		GoLiveService.Page page = this.goLive.requests((status != null) ? status : GoLiveRequestView.Status.PENDING,
				Optional.ofNullable(market), size, decode(cursor));
		return new AdminGoLiveRequestListResponse(
				page.items().stream().map(AdminGoLiveRequestResponse::from).toList(), encode(page.next()));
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

	/**
	 * The opaque cursor: the position after a page (its last request's time and ID), base64url. It
	 * names no market and no filter: each page applies the caller's visibility and filters again,
	 * so a cursor reveals nothing the caller cannot list. One this API did not issue is a 400.
	 */
	private static @Nullable String encode(GoLiveService.@Nullable Position position) {
		if (position == null) {
			return null;
		}
		String raw = position.requestedAt() + "|" + position.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
	}

	private static GoLiveService.@Nullable Position decode(@Nullable String cursor) {
		if (cursor == null) {
			return null;
		}
		try {
			if (cursor.length() > 200) {
				throw new IllegalArgumentException("Too long");
			}
			String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			int bar = raw.indexOf('|');
			return new GoLiveService.Position(Instant.parse(raw.substring(0, bar)), UUID.fromString(raw.substring(bar + 1)));
		}
		catch (RuntimeException ex) {
			throw new BadMarketSetupRequestException();
		}
	}

	private AdminGoLiveRequestResponse read(UUID requestId) {
		return AdminGoLiveRequestResponse.from(this.goLive.request(requestId));
	}

}
