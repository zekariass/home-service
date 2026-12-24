package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Promotion of configuration between environments (Design §5.6): a published version is exported
 * from one environment (for example staging) as a {@link ConfigBundle}, reviewed in the target
 * (for example production) as a diff, and imported there as a version awaiting maker-checker
 * approval. Approving it with {@link ConfigVersions#approve} publishes a version with exactly the
 * exported content and hash. This replaces re-typing changes by hand in production.
 * <p>
 * Bundles carry a content hash, which detects changes, but no signature: see {@link ConfigBundle}
 * on integrity and authenticity. Market scope, transactions, types and locks work as in
 * {@link ConfigVersions}.
 */
public interface ConfigPromotion {

	/**
	 * Exports a published (or archived) version.
	 * @throws IllegalStateException if the version was never published
	 */
	ConfigBundle export(ConfigType type, UUID versionId);

	/**
	 * What importing {@code bundle} would change here, without changing anything.
	 * @throws InvalidConfigBundleException if the bundle does not match {@code type} or the
	 * current market
	 */
	ConfigImportPreview preview(ConfigType type, ConfigBundle bundle);

	/**
	 * Imports {@code bundle} as the key's next version, awaiting approval ({@code PENDING_APPROVAL},
	 * event {@code IMPORT}), and records the import in the status history and the audit log. The
	 * importer is its maker, so someone else must approve it.
	 * @param effectiveFrom when it should take effect here once approved, or {@code null} for at
	 * approval
	 * @throws InvalidConfigBundleException if the bundle does not match {@code type}, its schema
	 * version or the current market
	 * @throws InvalidConfigContentException if the content is not canonical (a bundle built in code
	 * with {@link ConfigContent#ofStored}) or the type's validator rejects it
	 * @throws ConfigVersionConflictException if the key already has an open version here, the
	 * bundle's content is already in effect or scheduled here, or the same source version was
	 * already imported here (and not rejected): a bundle is imported once
	 * @throws IllegalArgumentException if the actor is not staff or the system
	 * @throws IllegalArgumentException if {@code effectiveFrom} is in the past
	 */
	ConfigVersion importForApproval(ConfigType type, ConfigBundle bundle, @Nullable Instant effectiveFrom,
			ConfigAction action);

}
