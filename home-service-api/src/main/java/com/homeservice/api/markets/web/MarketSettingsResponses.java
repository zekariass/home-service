package com.homeservice.api.markets.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.markets.MarketSettingsContent;
import com.homeservice.api.markets.MarketSettingsView;
import com.homeservice.api.markets.MarketStatus;
import org.jspecify.annotations.Nullable;

/** The response bodies of the settings versions (markets.yaml), mapped by hand from the views. */
final class MarketSettingsResponses {

	private MarketSettingsResponses() {
	}

	/** AdminMarketSettingsVersionSummary. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketSettingsVersionSummaryResponse(int version, UUID versionId, String section, String ref,
			ConfigVersionLifecycle.Status status, long lockVersion, boolean inEffect, @Nullable Instant effectiveFrom,
			@Nullable Instant requestedEffectiveFrom, @Nullable String changeSummary, String contentHash,
			@Nullable UUID createdBy, Instant createdAt, Instant updatedAt, @Nullable UUID submittedBy,
			@Nullable Instant submittedAt, @Nullable UUID publishedBy, @Nullable Instant publishedAt,
			@Nullable String decisionReason) {

		static AdminMarketSettingsVersionSummaryResponse from(MarketSettingsView.Version version) {
			return new AdminMarketSettingsVersionSummaryResponse(version.version(), version.versionId(),
					version.section(), version.ref(), version.status(), version.lockVersion(), version.inEffect(),
					version.effectiveFrom(), version.requestedEffectiveFrom(), version.changeSummary(),
					version.contentHash(), version.createdBy(), version.createdAt(), version.updatedAt(),
					version.submittedBy(), version.submittedAt(), version.publishedBy(), version.publishedAt(),
					version.decisionReason());
		}

	}

	/** AdminSettingsReference. */
	record AdminSettingsReferenceResponse(String pointer, MarketSettingsView.Kind kind, String name, boolean available) {

		static AdminSettingsReferenceResponse from(MarketSettingsView.Reference reference) {
			return new AdminSettingsReferenceResponse(reference.pointer(), reference.kind(), reference.name(),
					reference.available());
		}

	}

	/** AdminMarketSettingsVersion: the summary with its content and references. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketSettingsVersionResponse(int version, UUID versionId, String section, String ref,
			ConfigVersionLifecycle.Status status, long lockVersion, boolean inEffect, @Nullable Instant effectiveFrom,
			@Nullable Instant requestedEffectiveFrom, @Nullable String changeSummary, String contentHash,
			@Nullable UUID createdBy, Instant createdAt, Instant updatedAt, @Nullable UUID submittedBy,
			@Nullable Instant submittedAt, @Nullable UUID publishedBy, @Nullable Instant publishedAt,
			@Nullable String decisionReason, MarketSettingsContent content,
			List<AdminSettingsReferenceResponse> references) {

		static AdminMarketSettingsVersionResponse from(MarketSettingsView.Version version) {
			return new AdminMarketSettingsVersionResponse(version.version(), version.versionId(), version.section(),
					version.ref(), version.status(), version.lockVersion(), version.inEffect(), version.effectiveFrom(),
					version.requestedEffectiveFrom(), version.changeSummary(), version.contentHash(),
					version.createdBy(), version.createdAt(), version.updatedAt(), version.submittedBy(),
					version.submittedAt(), version.publishedBy(), version.publishedAt(), version.decisionReason(),
					version.content(), version.references().stream().map(AdminSettingsReferenceResponse::from).toList());
		}

	}

	/** AdminMarketSettingsVersionList, newest first. */
	record AdminMarketSettingsVersionListResponse(List<AdminMarketSettingsVersionSummaryResponse> items) {

	}

	/**
	 * AdminMarketSettingsSection. {@code contentSchema} is a module section's JSON Schema; the markets
	 * module's sections have none, and no module registers a section yet.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminMarketSettingsSectionResponse(String section, String ownerModule, boolean requiredForGoLive,
			boolean approvalRequired, @Nullable AdminMarketSettingsVersionSummaryResponse inEffect,
			@Nullable AdminMarketSettingsVersionSummaryResponse open,
			List<AdminMarketSettingsVersionSummaryResponse> scheduled, @Nullable Map<String, Object> contentSchema) {

		static AdminMarketSettingsSectionResponse from(MarketSettingsView.Section section) {
			MarketSettingsView.Version inEffect = section.inEffect();
			MarketSettingsView.Version open = section.open();
			return new AdminMarketSettingsSectionResponse(section.section(), section.ownerModule(),
					section.requiredForGoLive(), section.approvalRequired(),
					(inEffect != null) ? AdminMarketSettingsVersionSummaryResponse.from(inEffect) : null,
					(open != null) ? AdminMarketSettingsVersionSummaryResponse.from(open) : null,
					section.scheduled().stream().map(AdminMarketSettingsVersionSummaryResponse::from).toList(), null);
		}

	}

	/** AdminMarketSettings. */
	record AdminMarketSettingsResponse(String marketCode, MarketStatus marketStatus,
			List<AdminMarketSettingsSectionResponse> sections) {

		static AdminMarketSettingsResponse from(MarketSettingsView settings) {
			return new AdminMarketSettingsResponse(settings.marketCode(), settings.marketStatus(),
					settings.sections().stream().map(AdminMarketSettingsSectionResponse::from).toList());
		}

	}

}
