package com.homeservice.api.markets;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import org.jspecify.annotations.Nullable;

/**
 * A market's settings sections as staff see them (markets.yaml AdminMarketSettings): each section
 * with whether go-live requires it, whether a publication needs approval now (Q4), and the version
 * in effect, the open one and the scheduled ones.
 */
public record MarketSettingsView(String marketCode, MarketStatus marketStatus, List<Section> sections) {

	public MarketSettingsView {
		sections = List.copyOf(sections);
	}

	/** AdminMarketSettingsSection. */
	public record Section(String section, String ownerModule, boolean requiredForGoLive, boolean approvalRequired,
			@Nullable Version inEffect, @Nullable Version open, List<Version> scheduled) {

		public Section {
			scheduled = List.copyOf(scheduled);
		}

	}

	/**
	 * One version of a section (markets.yaml AdminMarketSettingsVersion). {@code lockVersion}
	 * changes with every change: the draft's edits and each status change.
	 */
	public record Version(int version, UUID versionId, String section, String ref, ConfigVersionLifecycle.Status status,
			long lockVersion, boolean inEffect, @Nullable Instant effectiveFrom, @Nullable Instant requestedEffectiveFrom,
			@Nullable String changeSummary, String contentHash, @Nullable UUID createdBy, Instant createdAt,
			Instant updatedAt, @Nullable UUID submittedBy, @Nullable Instant submittedAt, @Nullable UUID publishedBy,
			@Nullable Instant publishedAt, @Nullable String decisionReason, MarketSettingsContent content,
			List<Reference> references) {

		public Version {
			references = List.copyOf(references);
		}

	}

	/** An adapter or secret the content names, and whether it is available in this cell now. */
	public record Reference(String pointer, Kind kind, String name, boolean available) {

	}

	public enum Kind {

		ADAPTER, SECRET

	}

}
