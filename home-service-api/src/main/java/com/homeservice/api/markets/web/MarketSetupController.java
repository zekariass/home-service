package com.homeservice.api.markets.web;

import java.util.Optional;
import java.util.UUID;

import com.homeservice.api.markets.AdminMarketView;
import com.homeservice.api.markets.MarketPackItem;
import com.homeservice.api.markets.MarketPackService;
import com.homeservice.api.markets.MarketPackView;
import com.homeservice.api.markets.MarketSetupService;
import com.homeservice.api.markets.MarketStatus;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminMarketInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminMarketPackEvidenceInput;
import com.homeservice.api.markets.web.MarketSetupRequests.AdminMarketPackEvidenceWithdrawalInput;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminMarketListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminMarketPackItemResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminMarketPackResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.AdminMarketResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.CurrencyListResponse;
import com.homeservice.api.markets.web.MarketSetupResponses.LanguageListResponse;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Market set-up in Admin (markets.yaml, MARKET SET-UP IN ADMIN), first slice: the platform
 * reference data, the markets of this cell, creating a DRAFT market, and its Market Pack with
 * staff evidence. Staff only; the services check the permissions.
 */
@RestController
class MarketSetupController {

	private final MarketSetupService setup;

	private final MarketPackService packs;

	private final MarketSetupCallers callers;

	MarketSetupController(MarketSetupService setup, MarketPackService packs, MarketSetupCallers callers) {
		this.setup = setup;
		this.packs = packs;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/reference/currencies")
	CurrencyListResponse currencies() {
		return CurrencyListResponse.from(this.setup.currencies());
	}

	@GetMapping("/api/v1/admin/reference/languages")
	LanguageListResponse languages() {
		return LanguageListResponse.from(this.setup.languages());
	}

	@GetMapping("/api/v1/admin/markets")
	AdminMarketListResponse markets(@RequestParam(required = false) @Nullable MarketStatus status) {
		return new AdminMarketListResponse(this.setup.markets(Optional.ofNullable(status))
			.stream()
			.map(market -> AdminMarketResponse.from(market, summary(market.id())))
			.toList());
	}

	@PostMapping("/api/v1/admin/markets")
	@ResponseStatus(HttpStatus.CREATED)
	AdminMarketResponse createMarket(@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketInput body) {
		var call = this.callers.call(idempotencyKey, "POST /api/v1/admin/markets", body);
		if (!body.code().matches("[A-Z]{2}")) {
			throw new BadMarketSetupRequestException();
		}
		UUID created = MarketScope.call(UuidV7.next(),
				() -> this.setup.createMarket(body.code(), body.general().toSettings(), call));
		return MarketScope.call(created, () -> AdminMarketResponse.from(this.setup.market(), summaryInScope()));
	}

	@GetMapping("/api/v1/admin/markets/{code}")
	AdminMarketResponse market(@PathVariable String code) {
		return this.callers.inMarket(code, () -> AdminMarketResponse.from(this.setup.market(), summaryInScope()));
	}

	@GetMapping("/api/v1/admin/markets/{code}/pack")
	AdminMarketPackResponse pack(@PathVariable String code) {
		return this.callers.inMarket(code, () -> AdminMarketPackResponse.from(this.packs.pack()));
	}

	@PutMapping("/api/v1/admin/markets/{code}/pack/items/{item}/evidence")
	AdminMarketPackItemResponse recordEvidence(@PathVariable String code, @PathVariable String item,
			@Valid @RequestBody AdminMarketPackEvidenceInput body) {
		MarketPackItem packItem = item(item);
		MarketPackView.ItemStatus outcome = switch (body.outcome()) {
			case "RECORDED" -> MarketPackView.ItemStatus.RECORDED;
			case "NOT_APPLICABLE" -> MarketPackView.ItemStatus.NOT_APPLICABLE;
			default -> throw new BadMarketSetupRequestException();
		};
		String reference = MarketSetupCallers.text(body.reference(), 200);
		String note = MarketSetupCallers.optionalText(body.note(), 1000);
		Long lockVersion = (body.lockVersion() != null) ? MarketSetupCallers.lockVersion(body.lockVersion()) : null;
		return this.callers.inMarket(code, () -> {
			this.packs.recordEvidence(packItem, outcome, reference, note, lockVersion);
			return AdminMarketPackItemResponse.from(this.packs.item(packItem));
		});
	}

	@PostMapping("/api/v1/admin/markets/{code}/pack/items/{item}/evidence/withdrawal")
	AdminMarketPackItemResponse withdrawEvidence(@PathVariable String code, @PathVariable String item,
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketPackEvidenceWithdrawalInput body) {
		MarketPackItem packItem = item(item);
		var call = this.callers.call(idempotencyKey,
				"POST /api/v1/admin/markets/" + code + "/pack/items/" + item + "/evidence/withdrawal", body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String reason = MarketSetupCallers.text(body.reason(), 500);
		return this.callers.inMarket(code, () -> {
			this.packs.withdrawEvidence(packItem, lockVersion, reason, call);
			return AdminMarketPackItemResponse.from(this.packs.item(packItem));
		});
	}

	private MarketPackView.@Nullable Summary summary(UUID marketId) {
		return MarketScope.call(marketId, this::summaryInScope);
	}

	private MarketPackView.@Nullable Summary summaryInScope() {
		return this.packs.summary().orElse(null);
	}

	private static MarketPackItem item(String item) {
		try {
			return MarketPackItem.valueOf(item);
		}
		catch (IllegalArgumentException ex) {
			throw new BadMarketSetupRequestException();
		}
	}

}
