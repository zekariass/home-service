package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A published configuration version was archived (the lifecycle's
 * {@code config-version-archived} side effect). Published through the transactional outbox in the
 * archiving transaction. Only a version that is not active can be archived, so this is one of
 * two things:
 * <ul>
 * <li>a superseded version was retired ({@link #cancelled()} is false): nothing changes for new
 * work, and records that used it still read it;</li>
 * <li>a scheduled version was cancelled before it took effect ({@link #cancelled()} is true): a
 * listener that already loaded it for {@code effectiveFrom}, for example into a cache, must drop
 * it, because it will never become active.</li>
 * </ul>
 *
 * @param eventId the event's ID
 * @param marketId the version's market
 * @param versionId the version's ID
 * @param type its {@link ConfigType#name() type name}
 * @param key its key
 * @param number its version number
 * @param effectiveFrom from when it was, or would have been, active
 * @param archivedAt when it was archived
 */
public record ConfigVersionArchived(UUID eventId, UUID marketId, UUID versionId, String type, String key,
		int number, Instant effectiveFrom, Instant archivedAt) implements MarketEvent {

	public ConfigVersionArchived {
		Objects.requireNonNull(eventId, "eventId");
		Objects.requireNonNull(marketId, "marketId");
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(effectiveFrom, "effectiveFrom");
		Objects.requireNonNull(archivedAt, "archivedAt");
	}

	/** Whether the version was still scheduled, so it never took effect. */
	public boolean cancelled() {
		return this.effectiveFrom.isAfter(this.archivedAt);
	}

	/** The version, as a record that used it would refer to it. */
	public ConfigVersionRef ref() {
		return new ConfigVersionRef(this.type, this.key, this.number);
	}

}
