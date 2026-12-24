package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Versioned configuration (Design §5.6): drafts, publication from a set time, maker-checker
 * approval, archiving, history and diffs, for every {@link ConfigType}. See the package
 * documentation for the model.
 * <p>
 * <b>Transactions.</b> Each method that changes a version runs in its own transaction, or joins
 * the caller's, and writes the version, its status-history row and its audit entry together.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope}, entered before the transaction starts,
 * and throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without one.
 * <p>
 * <b>Errors.</b> A status change the lifecycle does not allow throws the engine's
 * {@link com.homeservice.api.shared.statemachine.TransitionRejectedException}; a version of
 * another type or market throws {@link ConfigVersionNotFoundException}; a type that is not the
 * registered bean throws {@link UnknownConfigTypeException}.
 * <p>
 * <b>Who.</b> Drafts are created and edited only by staff or the system
 * ({@link IllegalArgumentException} otherwise); the lifecycle table says who may apply each
 * status change. The <em>makers</em> of a version are its creator, everyone who edited it, the
 * staff member who submitted it and, for an import, the source environment's creator and
 * editors; none of them can approve it.
 * <p>
 * <b>Times.</b> Effective times are {@link Instant}s. Admin works in the market's local time
 * (for example 00:00 in Addis Ababa); the calling module converts that wall-clock time to an
 * instant with the market's IANA time zone before calling.
 * <p>
 * <b>Locks.</b> Every change locks its key (a transaction-scoped advisory lock) and then the
 * version's row. A transaction that changes versions of several keys must change them in one
 * fixed order (by type name, then key), or two such transactions can deadlock.
 * <p>
 * <b>Events.</b> Publication, directly or by approval, publishes {@link ConfigVersionPublished}
 * in the same transaction, and archiving publishes {@link ConfigVersionArchived}.
 * <p>
 * <b>Content.</b> Content written by {@link #createDraft} and {@link #updateDraft} must be
 * canonical ({@link ConfigContent#requireCanonical()}); content from
 * {@link ConfigContent#parse}, {@link ConfigContent#of} or {@link ConfigContent#from} always is.
 */
public interface ConfigVersions {

	/**
	 * Creates the next version of {@code key} as a draft. A key has at most one open version (a
	 * draft or one awaiting approval) at a time.
	 * @throws InvalidConfigContentException if the content is not canonical or the type's
	 * validator rejects it
	 * @throws ConfigVersionConflictException if the key already has an open version
	 */
	ConfigVersion createDraft(ConfigType type, String key, ConfigContent content, @Nullable String changeSummary,
			ConfigAction action);

	/**
	 * Replaces a draft's content and change summary.
	 * @param expectedRevision the {@link ConfigVersion#revision()} the editor read
	 * @throws ConfigVersionNotEditableException if the version is no longer a draft
	 * @throws ConfigVersionConflictException if the draft changed since it was read
	 * @throws InvalidConfigContentException if the content is not canonical or the type's
	 * validator rejects it
	 */
	ConfigVersion updateDraft(ConfigType type, UUID versionId, long expectedRevision, ConfigContent content,
			@Nullable String changeSummary, ConfigAction action);

	/**
	 * Publishes a draft directly, active from {@code effectiveFrom} (publish-at), or from now if
	 * {@code null}. Refused by the lifecycle when the type requires approval.
	 * @throws IllegalArgumentException if {@code effectiveFrom} is in the past
	 * @throws ConfigVersionConflictException if another published version of the key takes effect
	 * later: archive that one first
	 */
	ConfigVersion publish(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom, ConfigAction action);

	/**
	 * Sends a draft for maker-checker approval, asking for it to be active from
	 * {@code effectiveFrom}, or from approval if {@code null}. Its content is frozen from now on.
	 * @throws IllegalArgumentException if {@code effectiveFrom} is in the past
	 * @throws ConfigVersionConflictException if another published version of the key takes effect
	 * after {@code effectiveFrom}
	 */
	ConfigVersion submitForApproval(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action);

	/**
	 * Approves a version awaiting approval, which publishes it. It takes effect at the requested
	 * time, or at the time of approval if that has already passed: a version never takes effect
	 * retroactively.
	 * @throws ConfigApprovalDeniedException if the {@link ConfigApprovalAuthority} refuses the
	 * approver
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException with guard
	 * {@code approver-is-not-maker} if the approver made the version
	 * @throws ConfigVersionConflictException if another published version of the key takes effect
	 * later
	 */
	ConfigVersion approve(ConfigType type, UUID versionId, ConfigAction action);

	/** Refuses a version awaiting approval. The action's reason is required. */
	ConfigVersion reject(ConfigType type, UUID versionId, ConfigAction action);

	/**
	 * Archives a published version that is not active right now: one already superseded, or one
	 * still scheduled, which cancels it. The action's reason is required. Publishes
	 * {@link ConfigVersionArchived}.
	 */
	ConfigVersion archive(ConfigType type, UUID versionId, ConfigAction action);

	/** Abandons a draft. */
	ConfigVersion discard(ConfigType type, UUID versionId, ConfigAction action);

	/** The version with this ID, if it exists in the current market and is of this type. */
	Optional<ConfigVersion> find(ConfigType type, UUID versionId);

	/**
	 * The version a record refers to, whatever has been published since.
	 * @throws ConfigVersionNotFoundException if it does not exist in the current market
	 */
	ConfigVersion get(ConfigType type, ConfigVersionRef ref);

	/**
	 * The version of {@code key} in effect at {@code at}: of the published versions, the one with
	 * the latest effective time at or before {@code at}. A version archived after {@code at}
	 * still counts for {@code at}, so the answer for a past time does not change when an old
	 * version is archived later. Use it to choose the version for new work; a record that already
	 * used a version keeps its {@link ConfigVersionRef}.
	 */
	Optional<ConfigVersion> activeAt(ConfigType type, String key, Instant at);

	/** Every version of {@code key}, oldest first: its readable history. */
	List<ConfigVersion> history(ConfigType type, String key);

	/**
	 * The makers of a version: everyone who may not approve it (creator, editors, submitter and,
	 * for an import, the source's creator and editors), for showing to the approver.
	 */
	Set<Actor> makers(ConfigType type, UUID versionId);

	/** The status timeline of one version, from its creation (status history, Design §8.5). */
	List<StatusHistoryEntry> timeline(ConfigType type, UUID versionId);

	/**
	 * What changed from one version to another of the same key.
	 * @throws IllegalArgumentException if they are versions of different keys
	 */
	ConfigDiff diff(ConfigType type, UUID fromVersionId, UUID toVersionId);

}
