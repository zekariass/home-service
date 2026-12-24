package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * A configuration version as stored, with its content.
 *
 * @param id the version's ID (UUIDv7)
 * @param marketId the market it configures
 * @param type the {@link ConfigType#name() type name}
 * @param key the configured thing
 * @param number its version number for that key, from 1. Numbers are never reused; a discarded or
 * rejected draft keeps its number, so published numbers can have gaps.
 * @param status where it is in its lifecycle
 * @param approvalRequired whether its type required approval when it was created; such a version
 * is never published directly
 * @param schemaVersion the format version of its content
 * @param content its content; never changes once it leaves {@code DRAFT}
 * @param basedOnNumber the published version that was the latest one when this draft was created,
 * if any: the default "before" side of its diff
 * @param changeSummary the maker's description of the change, if given
 * @param revision increases with every edit of a draft, for optimistic locking
 * @param createdBy who created it (or imported it)
 * @param createdAt when
 * @param updatedBy who last edited the draft (the creator if nobody has)
 * @param updatedAt when it last changed in any way
 * @param requestedEffectiveFrom the effective time asked for when it was submitted or imported
 * for approval
 * @param submittedBy who submitted or imported it for approval, if it went through approval
 * @param submittedAt when
 * @param effectiveFrom from when it is active, once published
 * @param publishedBy who published it, or who approved it
 * @param publishedAt when it was published or approved
 * @param closedBy who archived, rejected or discarded it
 * @param closedAt when
 * @param closedReason why
 * @param imported where it came from, if it was imported from another environment
 */
public record ConfigVersion(UUID id, UUID marketId, String type, String key, int number, Status status,
		boolean approvalRequired, int schemaVersion, ConfigContent content, @Nullable Integer basedOnNumber,
		@Nullable String changeSummary,
		long revision, Actor createdBy, Instant createdAt, Actor updatedBy, Instant updatedAt,
		@Nullable Instant requestedEffectiveFrom, @Nullable Actor submittedBy, @Nullable Instant submittedAt,
		@Nullable Instant effectiveFrom, @Nullable Actor publishedBy, @Nullable Instant publishedAt,
		@Nullable Actor closedBy, @Nullable Instant closedAt, @Nullable String closedReason,
		@Nullable ImportProvenance imported) {

	public ConfigVersion {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(marketId, "marketId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(content, "content");
	}

	/** The reference a record stores to read this version again. */
	public ConfigVersionRef ref() {
		return new ConfigVersionRef(this.type, this.key, this.number);
	}

	/** Whether its content can still be edited: only a draft can. */
	public boolean editable() {
		return this.status == Status.DRAFT;
	}

	/** Whether it is published and its effective time is after {@code now}. */
	public boolean scheduledAt(Instant now) {
		return this.status == Status.PUBLISHED && this.effectiveFrom != null && this.effectiveFrom.isAfter(now);
	}

	/**
	 * Where an imported version came from, shown to its approver. The source's creator and
	 * editors count as its makers here too, so none of them can approve the import.
	 *
	 * @param sourceEnvironment the environment it was exported from, for example {@code staging}
	 * @param sourceVersionId the version's ID there
	 * @param sourceVersionNumber its version number there; numbers are per environment, so this
	 * one may differ
	 * @param sourceMakers who created, edited and published it there
	 */
	public record ImportProvenance(String sourceEnvironment, UUID sourceVersionId, int sourceVersionNumber,
			SourceMakers sourceMakers) {

		public ImportProvenance {
			Objects.requireNonNull(sourceEnvironment, "sourceEnvironment");
			Objects.requireNonNull(sourceVersionId, "sourceVersionId");
			Objects.requireNonNull(sourceMakers, "sourceMakers");
		}

	}

	/**
	 * The people (internal IDs, never personal data) who made a version in its source
	 * environment.
	 *
	 * @param createdBy who created it
	 * @param editors everyone who created or edited it, in revision order, without repeats
	 * @param publishedBy who published or approved it
	 */
	public record SourceMakers(Actor createdBy, List<Actor> editors, Actor publishedBy) {

		public SourceMakers {
			Objects.requireNonNull(createdBy, "createdBy");
			editors = List.copyOf(editors);
			Objects.requireNonNull(publishedBy, "publishedBy");
		}

	}

}
