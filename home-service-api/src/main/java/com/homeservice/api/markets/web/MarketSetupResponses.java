package com.homeservice.api.markets.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.markets.AdminMarketView;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.GoLiveRequestView;
import com.homeservice.api.markets.GoLiveService;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketPackItem;
import com.homeservice.api.markets.MarketPackView;
import com.homeservice.api.markets.MarketStatus;
import org.jspecify.annotations.Nullable;

/** The response bodies of market set-up (markets.yaml), mapped by hand from the services' views. */
final class MarketSetupResponses {

	private MarketSetupResponses() {
	}

	/** CurrencyList. */
	record CurrencyListResponse(List<CurrencyResponse> items) {

		static CurrencyListResponse from(List<CurrencyView> currencies) {
			return new CurrencyListResponse(currencies.stream().map(CurrencyResponse::from).toList());
		}

	}

	/** LanguageList. */
	record LanguageListResponse(List<LanguageResponse> items) {

		static LanguageListResponse from(List<LanguageView> languages) {
			return new LanguageListResponse(languages.stream().map(LanguageResponse::from).toList());
		}

	}

	/** AdminMarketPackSummary. */
	record AdminMarketPackSummaryResponse(boolean complete, int itemsDone, int itemsTotal, Instant evaluatedAt) {

		static AdminMarketPackSummaryResponse from(MarketPackView.Summary summary) {
			return new AdminMarketPackSummaryResponse(summary.complete(), summary.itemsDone(), summary.itemsTotal(),
					summary.evaluatedAt());
		}

	}

	/** AdminMarket. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketResponse(UUID id, String code, String name, MarketStatus status, String defaultCurrency,
			List<String> languages, String defaultLanguage, String timeZone, @Nullable Instant liveSince,
			@Nullable UUID pendingGoLiveRequestId, @Nullable AdminMarketPackSummaryResponse pack, Instant createdAt,
			@Nullable UUID createdBy) {

		static AdminMarketResponse from(AdminMarketView market, MarketPackView.@Nullable Summary pack) {
			return new AdminMarketResponse(market.id(), market.code(), market.name(), market.status(),
					market.defaultCurrency(), market.languages(), market.defaultLanguage(), market.timeZone(),
					market.liveSince(), market.pendingGoLiveRequestId(),
					(pack != null) ? AdminMarketPackSummaryResponse.from(pack) : null, market.createdAt(),
					market.createdBy());
		}

	}

	/** AdminMarketList. */
	record AdminMarketListResponse(List<AdminMarketResponse> items) {

	}

	/** The outcome of recorded evidence. */
	enum EvidenceOutcome {

		RECORDED, NOT_APPLICABLE

	}

	/** AdminMarketPackEvidence. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketPackEvidenceResponse(EvidenceOutcome outcome, String reference, @Nullable String note,
			UUID recordedBy, Instant recordedAt, long lockVersion) {

		static AdminMarketPackEvidenceResponse from(MarketPackView.Evidence evidence) {
			return new AdminMarketPackEvidenceResponse(EvidenceOutcome.valueOf(evidence.outcome().name()),
					evidence.reference(), evidence.note(), evidence.recordedBy(), evidence.recordedAt(),
					evidence.lockVersion());
		}

	}

	/** AdminMarketPackFailure. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketPackFailureResponse(String code, @Nullable String section, @Nullable String language,
			@Nullable String subject, @Nullable Integer count) {

		static AdminMarketPackFailureResponse from(MarketPackView.Failure failure) {
			return new AdminMarketPackFailureResponse(failure.code(), failure.section(), failure.language(),
					failure.subject(), failure.count());
		}

	}

	/** AdminMarketPackItem. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketPackItemResponse(MarketPackItem code, @Nullable Integer packSection, MarketPackItem.Kind kind,
			MarketPackView.ItemStatus status, boolean notApplicableAllowed,
			List<AdminMarketPackFailureResponse> failures, @Nullable AdminMarketPackEvidenceResponse evidence) {

		static AdminMarketPackItemResponse from(MarketPackView.Item item) {
			MarketPackView.Evidence evidence = item.evidence();
			return new AdminMarketPackItemResponse(item.code(), item.code().packSection(), item.kind(), item.status(),
					item.code().notApplicableAllowed(),
					item.failures().stream().map(AdminMarketPackFailureResponse::from).toList(),
					(evidence != null) ? AdminMarketPackEvidenceResponse.from(evidence) : null);
		}

	}

	/** AdminMarketPack. */
	record AdminMarketPackResponse(String marketCode, MarketStatus marketStatus, boolean complete, Instant evaluatedAt,
			String fingerprint, List<AdminMarketPackItemResponse> items) {

		static AdminMarketPackResponse from(MarketPackView pack) {
			return new AdminMarketPackResponse(pack.marketCode(), pack.marketStatus(), pack.complete(),
					pack.evaluatedAt(), pack.fingerprint(),
					pack.items().stream().map(AdminMarketPackItemResponse::from).toList());
		}

	}

	/** AdminGoLiveRequest. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminGoLiveRequestResponse(UUID id, String marketCode, GoLiveRequestView.Status status, long lockVersion,
			UUID requestedBy, Instant requestedAt, @Nullable String note, String packFingerprint,
			@Nullable UUID decidedBy, @Nullable Instant decidedAt, @Nullable String decisionReason,
			@Nullable UUID withdrawnBy, @Nullable Instant withdrawnAt, @Nullable String withdrawalReason,
			boolean callerCanDecide) {

		static AdminGoLiveRequestResponse from(GoLiveService.Readable readable) {
			GoLiveRequestView request = readable.request();
			return new AdminGoLiveRequestResponse(request.id(), request.marketCode(), request.status(),
					request.lockVersion(), request.requestedBy(), request.requestedAt(), request.note(),
					request.packFingerprint(), request.decidedBy(), request.decidedAt(), request.decisionReason(),
					request.withdrawnBy(), request.withdrawnAt(), request.withdrawalReason(),
					readable.callerCanDecide());
		}

	}

}
