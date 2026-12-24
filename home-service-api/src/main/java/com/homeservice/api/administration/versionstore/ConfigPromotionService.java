package com.homeservice.api.administration.versionstore;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigBundle;
import com.homeservice.api.administration.versioning.ConfigDiff;
import com.homeservice.api.administration.versioning.ConfigImportPreview;
import com.homeservice.api.administration.versioning.ConfigPromotion;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersion.ImportProvenance;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.InvalidConfigBundleException;
import com.homeservice.api.administration.versionstore.ConfigVersionRepository.NewVersion;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * {@link ConfigPromotion} on the {@code config_versions} table. An import is stored as the key's
 * next version in {@code PENDING_APPROVAL}, with its source recorded, and approved through
 * {@link com.homeservice.api.administration.versioning.ConfigVersions#approve}.
 */
@Service
class ConfigPromotionService implements ConfigPromotion {

	private final ConfigVersionRepository repository;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final Clock clock;

	private final String environmentName;

	ConfigPromotionService(ConfigVersionRepository repository, StatusHistory statusHistory, AuditLog auditLog,
			Clock clock, Environment environment) {
		this.repository = repository;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.clock = clock;
		String[] profiles = environment.getActiveProfiles();
		this.environmentName = (profiles.length > 0) ? String.join("+", profiles) : "default";
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigBundle export(ConfigType type, UUID versionId) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(versionId, "versionId");
		ConfigVersion version = this.repository.find(MarketScope.require(), versionId)
			.filter(candidate -> candidate.type().equals(type.name()))
			.orElseThrow(() -> new ConfigVersionNotFoundException("Config version %s of type %s does not exist in the "
				.formatted(versionId, type.name()) + "current market"));
		Instant effectiveFrom = version.effectiveFrom();
		if (effectiveFrom == null) {
			throw new IllegalStateException("Only published versions can be exported; config version "
					+ version.ref() + " is " + version.status());
		}
		return new ConfigBundle(this.environmentName, now(), version.marketId(), version.type(), version.key(),
				version.id(), version.number(), version.schemaVersion(), effectiveFrom, version.changeSummary(),
				version.content());
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigImportPreview preview(ConfigType type, ConfigBundle bundle) {
		UUID marketId = checkBundle(type, bundle);
		ConfigVersion compareWith = this.repository.latestPublished(marketId, type.name(), bundle.key()).orElse(null);
		return new ConfigImportPreview(bundle, compareWith,
				ConfigDiff.between((compareWith != null) ? compareWith.content() : null, bundle.content()));
	}

	@Override
	@Transactional
	public ConfigVersion importForApproval(ConfigType type, ConfigBundle bundle, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		Objects.requireNonNull(action, "action");
		UUID marketId = checkBundle(type, bundle);
		type.validate(bundle.content());
		Instant now = now();
		if (effectiveFrom != null && effectiveFrom.isBefore(now)) {
			throw new IllegalArgumentException("A config version cannot take effect in the past (" + effectiveFrom
					+ " is before " + now + "): leave the time empty to take effect at approval");
		}
		this.repository.lockKey(marketId, type.name(), bundle.key());
		if (this.repository.hasOpenVersion(marketId, type.name(), bundle.key())) {
			throw new ConfigVersionConflictException(("Config %s/%s already has an open version (a draft or one "
					+ "awaiting approval): finish or discard it before importing").formatted(type.name(), bundle.key()));
		}
		UUID id = UuidV7.next();
		Integer basedOn = this.repository.activeAt(marketId, type.name(), bundle.key(), now)
			.map(ConfigVersion::number)
			.orElse(null);
		this.repository.insert(new NewVersion(id, marketId, type.name(), bundle.key(),
				this.repository.nextNumber(marketId, type.name(), bundle.key()), Status.PENDING_APPROVAL,
				bundle.schemaVersion(), bundle.content(), basedOn, bundle.changeSummary(),
				new ImportProvenance(bundle.sourceEnvironment(), bundle.sourceVersionId(), bundle.sourceVersionNumber()),
				action.actor(), now, true,
				(effectiveFrom != null) ? ConfigVersionRepository.micros(effectiveFrom) : null));
		this.statusHistory.recordTransition(StatusChange.created(ConfigVersionLifecycle.RECORD_TYPE, id, marketId,
				Status.PENDING_APPROVAL, "IMPORT", action.actor(), action.source(), action.reason(), now));
		ConfigVersion version = this.repository.find(marketId, id).orElseThrow();
		this.auditLog.append(new AuditRecord(action.actor(), "config.version.imported",
				ConfigVersionLifecycle.RECORD_TYPE, id.toString(), marketId, importDetails(version)));
		return version;
	}

	private static Map<String, Object> importDetails(ConfigVersion version) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("type", version.type());
		details.put("key", version.key());
		details.put("versionNumber", version.number());
		details.put("contentHash", version.content().hash());
		details.put("toStatus", version.status().name());
		ImportProvenance imported = Objects.requireNonNull(version.imported());
		details.put("sourceEnvironment", imported.sourceEnvironment());
		details.put("sourceVersionId", imported.sourceVersionId().toString());
		details.put("sourceVersionNumber", imported.sourceVersionNumber());
		if (version.requestedEffectiveFrom() != null) {
			details.put("requestedEffectiveFrom", version.requestedEffectiveFrom().toString());
		}
		return details;
	}

	/** Checks that the bundle fits the type and the current market, and returns the market. */
	private static UUID checkBundle(ConfigType type, ConfigBundle bundle) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(bundle, "bundle");
		UUID marketId = MarketScope.require();
		if (!bundle.type().equals(type.name())) {
			throw new InvalidConfigBundleException(
					"Config bundle is of type %s, not %s".formatted(bundle.type(), type.name()));
		}
		if (!bundle.marketId().equals(marketId)) {
			throw new InvalidConfigBundleException(
					"Config bundle is for market %s, not the current market %s".formatted(bundle.marketId(), marketId));
		}
		if (bundle.schemaVersion() != type.schemaVersion()) {
			throw new InvalidConfigBundleException(("Config bundle content has schema version %d, but %s here uses "
					+ "schema version %d: deploy the same release in both environments first").formatted(
							bundle.schemaVersion(), type.name(), type.schemaVersion()));
		}
		return marketId;
	}

	private Instant now() {
		return ConfigVersionRepository.micros(this.clock.instant());
	}

}
