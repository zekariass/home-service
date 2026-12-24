/**
 * Versioned configuration (Design §5.6): the draft, publish-at and archive lifecycle that every
 * configuration module uses for its forms, pricing rules, pay rules, policies and notification
 * templates. Published to every module as the {@code versioning} named interface of the
 * administration module, which owns configuration history and maker-checker approvals (Design
 * §15.2).
 * <p>
 * <b>Model.</b> A module declares one {@link com.homeservice.api.administration.versioning.ConfigType
 * ConfigType} per kind of configuration, for example {@code pricing.rule-set}. Each configured
 * thing of that type has a key chosen by the module (for example a service variant's code), and
 * each key has numbered versions 1, 2, 3, ... per market. A version's content is a JSON object,
 * held as {@link com.homeservice.api.administration.versioning.ConfigContent ConfigContent} in one
 * canonical form with a SHA-256 hash, so the same content always has the same hash, in every
 * environment.
 * <p>
 * <b>Lifecycle.</b> {@link com.homeservice.api.administration.versioning.ConfigVersionLifecycle}
 * is the transition table (P0.11 engine): an edit creates a {@code DRAFT}; publishing makes it
 * {@code PUBLISHED} and active from a set time (publish-at), directly or, where the type requires
 * it or the module asks for it, through maker-checker approval ({@code PENDING_APPROVAL}); a
 * published version can be {@code ARCHIVED} once it is superseded or while it is still scheduled.
 * Every transition writes one status-history row, and publishing, approval, rejection, archiving
 * and import also write an audit entry, in the same transaction.
 * <p>
 * <b>Immutability.</b> Only a draft can be edited. Once a version leaves {@code DRAFT}, its
 * content, hash, type, key and number never change, and once published, nor do its publication
 * time and publisher. This is enforced twice: by
 * {@link com.homeservice.api.administration.versioning.ConfigVersions} and by a database trigger
 * that rejects any other UPDATE (and every DELETE) of the {@code config_versions} table. Old
 * versions stay readable for good.
 * <p>
 * <b>References.</b> A record that used a configuration (a request, an offer, an agreement, an
 * earning) stores the version it used, as a
 * {@link com.homeservice.api.administration.versioning.ConfigVersionRef ConfigVersionRef} or the
 * version's ID, and reads it back with {@link
 * com.homeservice.api.administration.versioning.ConfigVersions#get(ConfigType, ConfigVersionRef)}.
 * It never looks up "the current version" again: that is
 * {@link com.homeservice.api.administration.versioning.ConfigVersions#activeAt}, only for new
 * work.
 * <p>
 * <b>Promotion between environments.</b>
 * {@link com.homeservice.api.administration.versioning.ConfigPromotion} exports a published
 * version as a {@link com.homeservice.api.administration.versioning.ConfigBundle ConfigBundle}
 * (readable JSON), previews it in the target environment as a
 * {@link com.homeservice.api.administration.versioning.ConfigDiff diff} against what is active
 * there, and imports it as a version awaiting approval. Approving it publishes a version with
 * identical content and hash.
 * <p>
 * <b>Market scope.</b> Configuration is per market. Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 * <p>
 * There are no REST endpoints here: each configuration module publishes its own Admin API in its
 * own contract and calls these services.
 */
@NamedInterface("versioning")
@NullMarked
package com.homeservice.api.administration.versioning;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
