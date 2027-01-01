package com.homeservice.api.markets.web;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.markets.IdempotentCall;
import com.homeservice.api.markets.MarketSettingsService;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsCancellation;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsDecision;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsDiscard;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsDraftInput;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsDraftUpdate;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsPublication;
import com.homeservice.api.markets.web.MarketSettingsRequests.AdminMarketSettingsSubmission;
import com.homeservice.api.markets.web.MarketSettingsRequests.Decision;
import com.homeservice.api.markets.web.MarketSettingsResponses.AdminMarketSettingsResponse;
import com.homeservice.api.markets.web.MarketSettingsResponses.AdminMarketSettingsVersionListResponse;
import com.homeservice.api.markets.web.MarketSettingsResponses.AdminMarketSettingsVersionResponse;
import com.homeservice.api.markets.web.MarketSettingsResponses.AdminMarketSettingsVersionSummaryResponse;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The settings sections of a market and their versions (markets.yaml, SETTINGS SECTIONS AND
 * VERSIONS). Staff only; {@link MarketSettingsService} checks the permissions, the market's status
 * and the content. This controller checks the request's shape (400) and answers every change with
 * the version as it is then.
 */
@RestController
class MarketSettingsController {

	private static final String SETTINGS = "/api/v1/admin/markets/{code}/settings";

	private static final String VERSIONS = SETTINGS + "/{section}/versions";

	private static final String VERSION = VERSIONS + "/{versionId}";

	private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

	private final MarketSettingsService settings;

	private final MarketSetupCallers callers;

	MarketSettingsController(MarketSettingsService settings, MarketSetupCallers callers) {
		this.settings = settings;
		this.callers = callers;
	}

	@GetMapping(SETTINGS)
	AdminMarketSettingsResponse settings(@PathVariable String code) {
		return this.callers.inMarket(code, () -> AdminMarketSettingsResponse.from(this.settings.settings()));
	}

	@GetMapping(VERSIONS)
	AdminMarketSettingsVersionListResponse versions(@PathVariable String code, @PathVariable String section) {
		return this.callers.inMarket(code, () -> new AdminMarketSettingsVersionListResponse(this.settings
			.versions(section)
			.stream()
			.map(AdminMarketSettingsVersionSummaryResponse::from)
			.toList()));
	}

	@PostMapping(VERSIONS)
	@ResponseStatus(HttpStatus.CREATED)
	AdminMarketSettingsVersionResponse createDraft(@PathVariable String code, @PathVariable String section,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsDraftInput body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, null, null), body);
		String changeSummary = MarketSetupCallers.optionalText(body.changeSummary(), 500);
		return this.callers.inMarket(code,
				() -> read(section, this.settings.createDraft(section, body.content(), changeSummary, call)));
	}

	@GetMapping(VERSION)
	AdminMarketSettingsVersionResponse version(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId) {
		return this.callers.inMarket(code, () -> read(section, versionId));
	}

	@PutMapping(VERSION)
	AdminMarketSettingsVersionResponse updateDraft(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId, @Valid @RequestBody AdminMarketSettingsDraftUpdate body) {
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String changeSummary = MarketSetupCallers.optionalText(body.changeSummary(), 500);
		return this.callers.inMarket(code, () -> {
			this.settings.updateDraft(section, versionId, lockVersion, body.content(), changeSummary);
			return read(section, versionId);
		});
	}

	@PostMapping(VERSION + "/publication")
	AdminMarketSettingsVersionResponse publish(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsPublication body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, versionId, "publication"), body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		Instant effectiveFrom = body.effectiveFrom();
		return this.callers.inMarket(code, () -> {
			this.settings.publish(section, versionId, lockVersion, effectiveFrom, call);
			return read(section, versionId);
		});
	}

	@PostMapping(VERSION + "/submission")
	AdminMarketSettingsVersionResponse submit(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsSubmission body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, versionId, "submission"), body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String note = MarketSetupCallers.optionalText(body.note(), 500);
		Instant effectiveFrom = body.effectiveFrom();
		return this.callers.inMarket(code, () -> {
			this.settings.submit(section, versionId, lockVersion, effectiveFrom, note, call);
			return read(section, versionId);
		});
	}

	@PostMapping(VERSION + "/decision")
	AdminMarketSettingsVersionResponse decide(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsDecision body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, versionId, "decision"), body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		boolean approve = body.decision() == Decision.APPROVE;
		String reason = approve ? MarketSetupCallers.optionalText(body.reason(), 500)
				: MarketSetupCallers.text(requireReason(body.reason()), 500);
		return this.callers.inMarket(code, () -> {
			this.settings.decide(section, versionId, lockVersion, approve, reason, call);
			return read(section, versionId);
		});
	}

	@PostMapping(VERSION + "/discard")
	AdminMarketSettingsVersionResponse discard(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsDiscard body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, versionId, "discard"), body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String reason = MarketSetupCallers.optionalText(body.reason(), 500);
		return this.callers.inMarket(code, () -> {
			this.settings.discard(section, versionId, lockVersion, reason, call);
			return read(section, versionId);
		});
	}

	@PostMapping(VERSION + "/cancellation")
	AdminMarketSettingsVersionResponse cancel(@PathVariable String code, @PathVariable String section,
			@PathVariable UUID versionId,
			@RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminMarketSettingsCancellation body) {
		IdempotentCall call = this.callers.call(idempotencyKey, path(code, section, versionId, "cancellation"), body);
		long lockVersion = MarketSetupCallers.lockVersion(body.lockVersion());
		String reason = MarketSetupCallers.text(body.reason(), 500);
		return this.callers.inMarket(code, () -> {
			this.settings.cancel(section, versionId, lockVersion, reason, call);
			return read(section, versionId);
		});
	}

	private AdminMarketSettingsVersionResponse read(String section, UUID versionId) {
		return AdminMarketSettingsVersionResponse.from(this.settings.version(section, versionId));
	}

	private static String requireReason(@Nullable String reason) {
		if (reason == null) {
			throw new BadMarketSetupRequestException();
		}
		return reason;
	}

	/** The request's path, for the Idempotency-Key's request hash. */
	private static String path(String code, String section, @Nullable UUID versionId, @Nullable String action) {
		StringBuilder path = new StringBuilder("POST /api/v1/admin/markets/").append(code)
			.append("/settings/")
			.append(section)
			.append("/versions");
		if (versionId != null) {
			path.append('/').append(versionId).append('/').append(action);
		}
		return path.toString();
	}

}
