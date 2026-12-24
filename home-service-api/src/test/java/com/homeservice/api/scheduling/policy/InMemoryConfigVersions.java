package com.homeservice.api.scheduling.policy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigDiff;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Just enough of {@link ConfigVersions} for unit tests of {@link PolicyService}: stored versions,
 * {@code get} and {@code activeAt}, in the current market. The real store is exercised by
 * {@code PolicyServiceIntegrationTest}.
 */
final class InMemoryConfigVersions implements ConfigVersions {

	private static final Actor MAKER = Actor.staff("staff-test-maker");

	private final List<ConfigVersion> stored = new ArrayList<>();

	/** Stores a version of {@code type} in {@code marketId}. */
	ConfigVersion put(UUID marketId, ConfigType type, String key, int number, Status status, int schemaVersion,
			String json, @Nullable Instant effectiveFrom) {
		Instant created = Instant.parse("2030-01-01T00:00:00Z");
		boolean published = status == Status.PUBLISHED || status == Status.ARCHIVED;
		ConfigVersion version = new ConfigVersion(UuidV7.next(), marketId, type.name(), key, number, status, true,
				schemaVersion, ConfigContent.parse(json), null, null, 0, MAKER, created, MAKER, created, null, null,
				null, effectiveFrom, published ? Actor.staff("staff-test-checker") : null, published ? created : null,
				null, null, null, null);
		this.stored.add(version);
		return version;
	}

	@Override
	public ConfigVersion get(ConfigType type, ConfigVersionRef ref) {
		UUID market = MarketScope.require();
		if (!ref.type().equals(type.name())) {
			throw new ConfigVersionNotFoundException("Config version " + ref + " is not of type " + type.name());
		}
		return this.stored.stream()
			.filter(version -> version.marketId().equals(market) && version.ref().equals(ref))
			.findFirst()
			.orElseThrow(() -> new ConfigVersionNotFoundException("Config version " + ref + " does not exist"));
	}

	@Override
	public Optional<ConfigVersion> activeAt(ConfigType type, String key, Instant at) {
		UUID market = MarketScope.require();
		return this.stored.stream()
			.filter(version -> version.marketId().equals(market) && version.type().equals(type.name())
					&& version.key().equals(key)
					&& (version.status() == Status.PUBLISHED || version.status() == Status.ARCHIVED)
					&& version.effectiveFrom() != null && !version.effectiveFrom().isAfter(at))
			.max(Comparator.comparing(ConfigVersion::effectiveFrom));
	}

	@Override
	public ConfigVersion createDraft(ConfigType type, String key, ConfigContent content, @Nullable String changeSummary,
			ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion updateDraft(ConfigType type, UUID versionId, long expectedRevision, ConfigContent content,
			@Nullable String changeSummary, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion publish(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion submitForApproval(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion approve(ConfigType type, UUID versionId, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion reject(ConfigType type, UUID versionId, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion archive(ConfigType type, UUID versionId, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigVersion discard(ConfigType type, UUID versionId, ConfigAction action) {
		throw new UnsupportedOperationException();
	}

	@Override
	public Optional<ConfigVersion> find(ConfigType type, UUID versionId) {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<ConfigVersion> history(ConfigType type, String key) {
		throw new UnsupportedOperationException();
	}

	@Override
	public Set<Actor> makers(ConfigType type, UUID versionId) {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<StatusHistoryEntry> timeline(ConfigType type, UUID versionId) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigDiff diff(ConfigType type, UUID fromVersionId, UUID toVersionId) {
		throw new UnsupportedOperationException();
	}

}
