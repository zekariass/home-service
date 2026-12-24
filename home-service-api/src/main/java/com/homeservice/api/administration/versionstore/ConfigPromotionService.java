package com.homeservice.api.administration.versionstore;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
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
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersion.ImportProvenance;
import com.homeservice.api.administration.versioning.ConfigVersion.SourceMakers;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.InvalidConfigBundleException;
import com.homeservice.api.administration.versionstore.ConfigVersionRepository.NewVersion;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * {@link ConfigPromotion} on the {@code config_versions} table. An import is stored as the key's
 * next version in {@code PENDING_APPROVAL}, with its source and source makers recorded, and
 * approved through {@link com.homeservice.api.administration.versioning.ConfigVersions#approve}.
 * <p>
 * The environment name written on exported bundles is the {@code home-service.environment}
 * property (for example {@code staging}), set per profile in {@code application.yaml}.
 */
@Service
class ConfigPromotionService implements ConfigPromotion {

	private final ConfigVersionRepository repository;

	private final ConfigTypeRegistry types;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final Clock clock;

	private final String environmentName;

	ConfigPromotionService(ConfigVersionRepository repository, ConfigTypeRegistry types, StatusHistory statusHistory,
			AuditLog auditLog, Clock clock, @Value("${home-service.environment}") String environmentName) {
		this.repository = repository;
		this.types = types;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.clock = clock;
		if (environmentName.isBlank()) {
			throw new IllegalStateException("home-service.environment must name this environment, for example staging");
		}
		this.environmentName = environmentName;
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigBundle export(ConfigType argument, UUID versionId) {
		ConfigType type = this.types.resolve(argument);
		Objects.requireNonNull(versionId, "versionId");
		UUID marketId = MarketScope.require();
		ConfigVersion version = this.repository.find(marketId, versionId)
			.filter(candidate -> candidate.type().equals(type.name()))
			.orElseThrow(() -> new ConfigVersionNotFoundException("Config version %s of type %s does not exist in the "
				.formatted(versionId, type.name()) + "current market"));
		Instant effectiveFrom = version.effectiveFrom();
		Actor publishedBy = version.publishedBy();
		if (effectiveFrom == null || publishedBy == null) {
			throw new IllegalStateException("Only published versions can be exported; config version "
					+ version.ref() + " is " + version.status());
		}
		SourceMakers makers = new SourceMakers(version.createdBy(), this.repository.editors(marketId, versionId),
				publishedBy);
		return new ConfigBundle(this.environmentName, now(), version.marketId(), version.type(), version.key(),
				version.id(), version.number(), version.schemaVersion(), effectiveFrom, version.changeSummary(), makers,
				version.content());
	}

	@Override
	@Transactional(readOnly = true)
	public ConfigImportPreview preview(ConfigType argument, ConfigBundle bundle) {
		ConfigType type = this.types.resolve(argument);
		UUID marketId = checkBundle(type, bundle);
		// The same baseline an imported version records as based_on_number: what is in effect now.
		ConfigVersion compareWith = this.repository.activeAt(marketId, type.name(), bundle.key(), now()).orElse(null);
		return new ConfigImportPreview(bundle, compareWith,
				ConfigDiff.between((compareWith != null) ? compareWith.content() : null, bundle.content()));
	}

	@Override
	@Transactional
	public ConfigVersion importForApproval(ConfigType argument, ConfigBundle bundle, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		ConfigType type = this.types.resolve(argument);
		ConfigVersionService.requireStaffOrSystem(action, "import configuration");
		UUID marketId = checkBundle(type, bundle);
		// A bundle built in code, rather than read with ConfigBundle.fromJson, may hold content that
		// skipped ConfigContent's rules.
		type.validate(bundle.content().requireCanonical());
		Instant now = now();
		Instant requested = (effectiveFrom != null) ? ConfigVersionService.notInThePast(effectiveFrom, now) : null;
		this.repository.lockKey(marketId, type.name(), bundle.key());
		ConfigVersionService.requireNoOpenVersion(this.repository, marketId, type.name(), bundle.key());
		if (this.repository.alreadyImported(marketId, type.name(), bundle.key(), bundle.sourceVersionId())) {
			throw new ConfigVersionConflictException("Version %d (%s) of %s/%s from %s was already imported here"
				.formatted(bundle.sourceVersionNumber(), bundle.sourceVersionId(), type.name(), bundle.key(),
						bundle.sourceEnvironment()));
		}
		ConfigVersion active = this.repository.activeAt(marketId, type.name(), bundle.key(), now).orElse(null);
		if (active != null && active.content().hash().equals(bundle.contentHash())) {
			throw new ConfigVersionConflictException(("Config %s/%s already has this content in effect here "
					+ "(version %d)").formatted(type.name(), bundle.key(), active.number()));
		}
		// The latest published version is the scheduled one, if there is one.
		this.repository.latestPublished(marketId, type.name(), bundle.key())
			.filter(latest -> latest.content().hash().equals(bundle.contentHash()))
			.ifPresent(scheduled -> {
				throw new ConfigVersionConflictException(("Config %s/%s already has this content published here "
						+ "(version %d, effective %s)").formatted(type.name(), bundle.key(), scheduled.number(),
								scheduled.effectiveFrom()));
			});
		UUID id = UuidV7.next();
		this.repository.insert(new NewVersion(id, marketId, type.name(), bundle.key(),
				this.repository.nextNumber(marketId, type.name(), bundle.key()), Status.PENDING_APPROVAL,
				type.publishApproval() == PublishApproval.REQUIRED, bundle.schemaVersion(), bundle.content(),
				(active != null) ? active.number() : null, bundle.changeSummary(),
				new ImportProvenance(bundle.sourceEnvironment(), bundle.sourceVersionId(), bundle.sourceVersionNumber(),
						bundle.sourceMakers()),
				action.actor(), now, true, requested));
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
		details.put("sourceCreatedBy", ConfigBundle.actorText(imported.sourceMakers().createdBy()));
		details.put("sourcePublishedBy", ConfigBundle.actorText(imported.sourceMakers().publishedBy()));
		if (version.requestedEffectiveFrom() != null) {
			details.put("requestedEffectiveFrom", version.requestedEffectiveFrom().toString());
		}
		return details;
	}

	/** Checks that the bundle fits the type and the current market, and returns the market. */
	private static UUID checkBundle(ConfigType type, ConfigBundle bundle) {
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
