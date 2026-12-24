package com.homeservice.api.administration.versionstore;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigApprovalAuthority;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigDiff;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Context;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Event;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotEditableException;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versionstore.ConfigVersionRepository.NewVersion;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * {@link ConfigVersions} on the {@code config_versions} table. Every status change goes through
 * {@link ConfigVersionLifecycle#TABLE} and writes, in the same transaction, the new status, one
 * status-history row and (for publication, submission, approval, rejection and archiving) one
 * audit entry.
 * <p>
 * <b>Concurrency.</b> Changes to one key's versions take a transaction-scoped advisory lock on the
 * key first, then lock the version's row, so numbering, the one-open-version rule and the order
 * of effective times hold under concurrent requests.
 */
@Service
class ConfigVersionService implements ConfigVersions {

	/**
	 * PROVISIONAL until P0.12 (identity and access) supplies a {@link ConfigApprovalAuthority}
	 * bean with roles and market-scoped permissions: any staff member other than the maker may
	 * approve. The lifecycle table already limits approval to staff and refuses the maker.
	 */
	private static final ConfigApprovalAuthority ANY_OTHER_STAFF_MEMBER = (approver, version) -> {
	};

	private final ConfigVersionRepository repository;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final ObjectProvider<ConfigApprovalAuthority> approvalAuthority;

	private final Clock clock;

	ConfigVersionService(ConfigVersionRepository repository, StatusHistory statusHistory, AuditLog auditLog,
			ObjectProvider<ConfigApprovalAuthority> approvalAuthority, Clock clock) {
		this.repository = repository;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.approvalAuthority = approvalAuthority;
		this.clock = clock;
	}

	@Override
	@Transactional
	public ConfigVersion createDraft(ConfigType type, String key, ConfigContent content, @Nullable String changeSummary,
			ConfigAction action) {
		Objects.requireNonNull(type, "type");
		ConfigVersionRef.checkKey(key);
		Objects.requireNonNull(content, "content");
		Objects.requireNonNull(action, "action");
		UUID marketId = MarketScope.require();
		type.validate(content);
		Instant now = now();
		this.repository.lockKey(marketId, type.name(), key);
		requireNoOpenVersion(marketId, type, key);
		UUID id = UuidV7.next();
		this.repository.insert(new NewVersion(id, marketId, type.name(), key,
				this.repository.nextNumber(marketId, type.name(), key), Status.DRAFT, type.schemaVersion(), content,
				activeNumber(marketId, type, key, now), changeSummary, null, action.actor(), now, false, null));
		this.statusHistory.recordTransition(StatusChange.created(ConfigVersionLifecycle.RECORD_TYPE, id, marketId,
				Status.DRAFT, "CREATE", action.actor(), action.source(), action.reason(), now));
		return load(marketId, type, id);
	}

	@Override
	@Transactional
	public ConfigVersion updateDraft(ConfigType type, UUID versionId, long expectedRevision, ConfigContent content,
			@Nullable String changeSummary, ConfigAction action) {
		Objects.requireNonNull(content, "content");
		UUID marketId = MarketScope.require();
		ConfigVersion version = lockVersion(marketId, type, versionId);
		if (!version.editable()) {
			throw new ConfigVersionNotEditableException(versionId, version.status());
		}
		if (version.revision() != expectedRevision) {
			throw new ConfigVersionConflictException(
					"Draft %s was changed by someone else since it was read (revision %d, not %d): reload it"
						.formatted(versionId, version.revision(), expectedRevision));
		}
		type.validate(content);
		if (!this.repository.updateDraft(marketId, versionId, expectedRevision, content, changeSummary,
				action.actor(), now())) {
			throw new ConfigVersionConflictException("Draft " + versionId + " changed while it was being edited");
		}
		return load(marketId, type, versionId);
	}

	@Override
	@Transactional
	public ConfigVersion publish(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		UUID marketId = MarketScope.require();
		Instant now = now();
		Instant effective = notInThePast(effectiveFrom, now);
		ConfigVersion version = lockVersionAndKey(marketId, type, versionId);
		TransitionResult<Status, Event> result = apply(version, Event.PUBLISH, action, type, now);
		requireEffectiveAfterPublished(marketId, type, version, effective);
		this.repository.markPublished(marketId, versionId, version.status(), effective, action.actor(), now);
		return recorded(marketId, type, versionId, result, action, now, "config.version.published");
	}

	@Override
	@Transactional
	public ConfigVersion submitForApproval(ConfigType type, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		UUID marketId = MarketScope.require();
		Instant now = now();
		if (effectiveFrom != null) {
			notInThePast(effectiveFrom, now);
		}
		ConfigVersion version = lockVersionAndKey(marketId, type, versionId);
		TransitionResult<Status, Event> result = apply(version, Event.SUBMIT_FOR_APPROVAL, action, type, now);
		this.repository.markSubmitted(marketId, versionId, effectiveFrom, action.actor(), now);
		return recorded(marketId, type, versionId, result, action, now, "config.version.submitted");
	}

	@Override
	@Transactional
	public ConfigVersion approve(ConfigType type, UUID versionId, ConfigAction action) {
		UUID marketId = MarketScope.require();
		Instant now = now();
		ConfigVersion version = lockVersionAndKey(marketId, type, versionId);
		TransitionResult<Status, Event> result = apply(version, Event.APPROVE, action, type, now);
		this.approvalAuthority.getIfAvailable(() -> ANY_OTHER_STAFF_MEMBER).checkMayApprove(action.actor(), version);
		// A version never takes effect retroactively: if the requested time has passed, it takes
		// effect now.
		Instant requested = version.requestedEffectiveFrom();
		Instant effective = (requested != null && requested.isAfter(now)) ? requested : now;
		requireEffectiveAfterPublished(marketId, type, version, effective);
		this.repository.markPublished(marketId, versionId, version.status(), effective, action.actor(), now);
		return recorded(marketId, type, versionId, result, action, now, "config.version.approved");
	}

	@Override
	@Transactional
	public ConfigVersion reject(ConfigType type, UUID versionId, ConfigAction action) {
		requireReason(action, "Rejecting");
		return close(type, versionId, Event.REJECT, action, "config.version.rejected");
	}

	@Override
	@Transactional
	public ConfigVersion archive(ConfigType type, UUID versionId, ConfigAction action) {
		requireReason(action, "Archiving");
		return close(type, versionId, Event.ARCHIVE, action, "config.version.archived");
	}

	@Override
	@Transactional
	public ConfigVersion discard(ConfigType type, UUID versionId, ConfigAction action) {
		return close(type, versionId, Event.DISCARD, action, null);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<ConfigVersion> find(ConfigType type, UUID versionId) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(versionId, "versionId");
		return this.repository.find(MarketScope.require(), versionId)
			.filter(version -> version.type().equals(type.name()));
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigVersion get(ConfigType type, ConfigVersionRef ref) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(ref, "ref");
		if (!ref.type().equals(type.name())) {
			throw new ConfigVersionNotFoundException("Config version " + ref + " is not of type " + type.name());
		}
		return this.repository.findByNumber(MarketScope.require(), ref.type(), ref.key(), ref.number())
			.orElseThrow(() -> new ConfigVersionNotFoundException(
					"Config version " + ref + " does not exist in the current market"));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<ConfigVersion> activeAt(ConfigType type, String key, Instant at) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(at, "at");
		return this.repository.activeAt(MarketScope.require(), type.name(), ConfigVersionRef.checkKey(key), at);
	}

	@Override
	@Transactional(readOnly = true)
	public List<ConfigVersion> history(ConfigType type, String key) {
		Objects.requireNonNull(type, "type");
		return this.repository.history(MarketScope.require(), type.name(), ConfigVersionRef.checkKey(key));
	}

	@Override
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> timeline(ConfigType type, UUID versionId) {
		UUID marketId = MarketScope.require();
		load(marketId, type, versionId);
		return this.statusHistory.timeline(marketId, ConfigVersionLifecycle.RECORD_TYPE, versionId);
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigDiff diff(ConfigType type, UUID fromVersionId, UUID toVersionId) {
		UUID marketId = MarketScope.require();
		ConfigVersion from = load(marketId, type, fromVersionId);
		ConfigVersion to = load(marketId, type, toVersionId);
		if (!from.key().equals(to.key())) {
			throw new IllegalArgumentException(
					"Config versions %s and %s configure different keys".formatted(from.ref(), to.ref()));
		}
		return ConfigDiff.between(from.content(), to.content());
	}

	private ConfigVersion close(ConfigType type, UUID versionId, Event event, ConfigAction action,
			@Nullable String auditAction) {
		UUID marketId = MarketScope.require();
		Instant now = now();
		ConfigVersion version = lockVersionAndKey(marketId, type, versionId);
		TransitionResult<Status, Event> result = apply(version, event, action, type, now);
		this.repository.markClosed(marketId, versionId, result.from(), result.to(), action.actor(), now,
				action.reason());
		return recorded(marketId, type, versionId, result, action, now, auditAction);
	}

	/** Applies the lifecycle table to the version, with the facts its guards read. */
	private TransitionResult<Status, Event> apply(ConfigVersion version, Event event, ConfigAction action,
			ConfigType type, Instant now) {
		boolean currentlyActive = this.repository.activeAt(version.marketId(), version.type(), version.key(), now)
			.map(active -> active.id().equals(version.id()))
			.orElse(false);
		Context context = new Context(type.publishApproval() == PublishApproval.REQUIRED,
				isMaker(action.actor(), version), currentlyActive);
		return ConfigVersionLifecycle.TABLE.apply(version.status(), event, action.actor(), context);
	}

	/** Writes the status-history row and, if given, the audit entry, and returns the version. */
	private ConfigVersion recorded(UUID marketId, ConfigType type, UUID versionId,
			TransitionResult<Status, Event> result, ConfigAction action, Instant now, @Nullable String auditAction) {
		this.statusHistory.recordTransition(ConfigVersionLifecycle.RECORD_TYPE, versionId, marketId, result,
				action.source(), action.reason(), now);
		ConfigVersion version = load(marketId, type, versionId);
		if (auditAction != null) {
			this.auditLog.append(new AuditRecord(action.actor(), auditAction, ConfigVersionLifecycle.RECORD_TYPE,
					versionId.toString(), marketId, auditDetails(version, result, action)));
		}
		return version;
	}

	static Map<String, Object> auditDetails(ConfigVersion version, TransitionResult<?, ?> result,
			ConfigAction action) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("type", version.type());
		details.put("key", version.key());
		details.put("versionNumber", version.number());
		details.put("contentHash", version.content().hash());
		details.put("fromStatus", result.from().name());
		details.put("toStatus", result.to().name());
		if (version.effectiveFrom() != null) {
			details.put("effectiveFrom", version.effectiveFrom().toString());
		}
		if (version.submittedBy() != null) {
			details.put("submittedBy", version.submittedBy().type().name() + ":" + version.submittedBy().id());
		}
		if (version.imported() != null) {
			details.put("sourceEnvironment", version.imported().sourceEnvironment());
			details.put("sourceVersionId", version.imported().sourceVersionId().toString());
			details.put("sourceVersionNumber", version.imported().sourceVersionNumber());
		}
		if (action.reason() != null) {
			details.put("reason", action.reason());
		}
		return details;
	}

	/** Whether the actor created, last edited, submitted or imported the version. */
	private static boolean isMaker(Actor actor, ConfigVersion version) {
		return actor.equals(version.createdBy()) || actor.equals(version.updatedBy())
				|| actor.equals(version.submittedBy());
	}

	private void requireNoOpenVersion(UUID marketId, ConfigType type, String key) {
		if (this.repository.hasOpenVersion(marketId, type.name(), key)) {
			throw new ConfigVersionConflictException(("Config %s/%s already has an open version (a draft or one "
					+ "awaiting approval): finish or discard it first").formatted(type.name(), key));
		}
	}

	/**
	 * Effective times of one key's published versions only move forward, so the version in effect
	 * is always the latest one published, and a scheduled change cannot be overtaken by accident:
	 * to publish earlier, archive the scheduled version first.
	 */
	private void requireEffectiveAfterPublished(UUID marketId, ConfigType type, ConfigVersion version,
			Instant effective) {
		this.repository.latestPublished(marketId, type.name(), version.key())
			.filter(latest -> latest.effectiveFrom() != null && latest.effectiveFrom().isAfter(effective))
			.ifPresent(latest -> {
				throw new ConfigVersionConflictException(("Config version %s would take effect at %s, before version %d "
						+ "(effective %s): archive version %d first to publish earlier").formatted(version.ref(),
								effective, latest.number(), latest.effectiveFrom(), latest.number()));
			});
	}

	private static Instant notInThePast(@Nullable Instant effectiveFrom, Instant now) {
		if (effectiveFrom == null) {
			return now;
		}
		Instant effective = ConfigVersionRepository.micros(effectiveFrom);
		if (effective.isBefore(now)) {
			throw new IllegalArgumentException("A config version cannot take effect in the past (" + effective
					+ " is before " + now + "): leave the time empty to publish now");
		}
		return effective;
	}

	private static void requireReason(ConfigAction action, String what) {
		if (action.reason() == null) {
			throw new IllegalArgumentException(what + " a config version needs a reason");
		}
	}

	private @Nullable Integer activeNumber(UUID marketId, ConfigType type, String key, Instant now) {
		return this.repository.activeAt(marketId, type.name(), key, now).map(ConfigVersion::number).orElse(null);
	}

	/** Locks the key's versions, then the version's row. */
	private ConfigVersion lockVersionAndKey(UUID marketId, ConfigType type, UUID versionId) {
		ConfigVersion version = load(marketId, type, versionId);
		this.repository.lockKey(marketId, version.type(), version.key());
		return lockVersion(marketId, type, versionId);
	}

	private ConfigVersion lockVersion(UUID marketId, ConfigType type, UUID versionId) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(versionId, "versionId");
		return this.repository.findForUpdate(marketId, versionId)
			.filter(version -> version.type().equals(type.name()))
			.orElseThrow(() -> notFound(type, versionId));
	}

	private ConfigVersion load(UUID marketId, ConfigType type, UUID versionId) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(versionId, "versionId");
		return this.repository.find(marketId, versionId)
			.filter(version -> version.type().equals(type.name()))
			.orElseThrow(() -> notFound(type, versionId));
	}

	private static ConfigVersionNotFoundException notFound(ConfigType type, UUID versionId) {
		return new ConfigVersionNotFoundException(
				"Config version %s of type %s does not exist in the current market".formatted(versionId, type.name()));
	}

	private Instant now() {
		return ConfigVersionRepository.micros(this.clock.instant());
	}

}
