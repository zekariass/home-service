package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A configuration version was published, directly or by approval (the lifecycle's
 * {@code config-version-published} side effect). Published through the transactional outbox in
 * the publishing transaction, so owning modules can react after it commits, for example by
 * refreshing a cache. It takes effect at {@code effectiveFrom}, which may be later than now: this
 * event says it was published, not that it became active.
 *
 * @param eventId the event's ID
 * @param marketId the version's market
 * @param versionId the version's ID
 * @param type its {@link ConfigType#name() type name}
 * @param key its key
 * @param number its version number
 * @param effectiveFrom from when it is active
 */
public record ConfigVersionPublished(UUID eventId, UUID marketId, UUID versionId, String type, String key,
		int number, Instant effectiveFrom) implements MarketEvent {

	public ConfigVersionPublished {
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(marketId, "marketId");
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

	/** The version, as a record that used it would refer to it. */
	public ConfigVersionRef ref() {
		return new ConfigVersionRef(this.type, this.key, this.number);
	}

}
