package com.homeservice.api.provider;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.persistence.CategoryActivationEntity;
import com.homeservice.api.provider.persistence.CategoryActivationRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentEntity;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries;
import com.homeservice.api.provider.persistence.ProviderQueries.RequirementSetRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SettingsRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SkillDefinitionRow;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.provider.persistence.ProviderSkillEntity;
import com.homeservice.api.provider.persistence.ProviderSkillRepository;
import com.homeservice.api.provider.persistence.ProviderZoneEntity;
import com.homeservice.api.provider.persistence.ProviderZoneRepository;
import com.homeservice.api.provider.persistence.StageRecordEntity;
import com.homeservice.api.provider.persistence.StageRecordRepository;
import com.homeservice.api.shared.events.MarketEvent;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * What the provider services share: loading and locking records, the market's requirements, the
 * satisfied-check rule, the stored current stage, the mapping to views with the withholding rules,
 * and the history, audit and event calls. Package-private; works in the caller's market scope and
 * transaction.
 */
@Component
class ProviderRecords {

	/** The status-history source of staff actions. */
	static final String STAFF_SOURCE = "admin-console";

	/** The status-history source of the module's own reactions (timers, side effects). */
	static final String SYSTEM_SOURCE = "provider-module";

	/** The status-history source of the provider's own actions in the provider app. */
	static final String PROVIDER_SOURCE = "provider-app";

	static final String SYSTEM_NAME = "provider";

	private final ProviderRepository providers;

	private final ProviderZoneRepository zones;

	private final StageRecordRepository stages;

	private final ProviderSkillRepository skills;

	private final CategoryActivationRepository activations;

	private final ProviderDocumentRepository documents;

	private final ProviderQueries queries;

	private final CatalogueService catalogue;

	private final MarketService markets;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final EntityManager entityManager;

	private final Clock clock;

	ProviderRecords(ProviderRepository providers, ProviderZoneRepository zones, StageRecordRepository stages,
			ProviderSkillRepository skills, CategoryActivationRepository activations,
			ProviderDocumentRepository documents, ProviderQueries queries, CatalogueService catalogue,
			MarketService markets, StatusHistory history, AuditLog audit, ApplicationEventPublisher events,
			EntityManager entityManager, Clock clock) {
		this.providers = providers;
		this.zones = zones;
		this.stages = stages;
		this.skills = skills;
		this.activations = activations;
		this.documents = documents;
		this.queries = queries;
		this.catalogue = catalogue;
		this.markets = markets;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.entityManager = entityManager;
		this.clock = clock;
	}

	/** The status-history source of an actor's action: the provider app, the admin console or the module. */
	static String sourceOf(Actor actor) {
		return switch (actor.type()) {
			case PROVIDER -> PROVIDER_SOURCE;
			case STAFF -> STAFF_SOURCE;
			default -> SYSTEM_SOURCE;
		};
	}

	// Loading and locking

	ProviderEntity find(UUID providerId) {
		return this.providers.findById(providerId).orElseThrow(() -> new ProviderNotFoundException(providerId));
	}

	/** The record, locked for the transaction, without changing its version. */
	ProviderEntity lock(UUID providerId) {
		return this.providers.findLockedById(providerId).orElseThrow(() -> new ProviderNotFoundException(providerId));
	}

	/**
	 * The record, locked, checked against the version the caller read, and its version bumped: for
	 * every change of the record, its stage outcomes, skills and activations included.
	 */
	ProviderEntity lockForChange(UUID providerId, long lockVersion) {
		ProviderEntity provider = lock(providerId);
		requireVersion(provider, lockVersion);
		this.entityManager.lock(provider, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
		return provider;
	}

	static void requireVersion(com.homeservice.api.shared.persistence.BaseEntity entity, long lockVersion) {
		if (entity.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(entity.getClass(), entity.getId());
		}
	}

	/** Writes pending changes, so that versions and times in the views are final. */
	void flush() {
		this.entityManager.flush();
	}

	Instant now() {
		return this.clock.instant();
	}

	/** Today in the market's time zone. */
	LocalDate today() {
		return LocalDate.ofInstant(now(), this.markets.currentMarket().timeZone());
	}

	java.time.ZoneId timeZone() {
		return this.markets.currentMarket().timeZone();
	}

	// Requirements

	SettingsRow settings() {
		return this.queries.findSettings()
			.orElseThrow(() -> new IllegalStateException("The market has no provider settings"));
	}

	Map<String, RequirementSetRow> requirementSets() {
		return this.queries.findRequirementSets()
			.stream()
			.collect(Collectors.toMap(RequirementSetRow::riskTierCode, Function.identity(), (a, b) -> a,
					LinkedHashMap::new));
	}

	List<SkillDefinitionRow> skillDefinitions() {
		return this.queries.findSkillDefinitions();
	}

	/** The active services of a category; empty for a category that is not active in the market. */
	List<ServiceSummaryView> activeServices(String categoryCode) {
		return this.catalogue.findActiveServices(categoryCode, null);
	}

	boolean isActiveCategory(String categoryCode) {
		return this.catalogue.findActiveCategories().stream().anyMatch(category -> category.code().equals(categoryCode));
	}

	/**
	 * The checks a provider needs for these categories: every stage the requirement sets name for
	 * the risk tiers of their active services. A tier without a requirement set adds none here;
	 * activation and eligibility refuse it (OPEN-QUESTION Q4).
	 */
	SortedSet<PipelineStage> requiredChecks(Collection<String> categoryCodes) {
		Map<String, RequirementSetRow> sets = requirementSets();
		SortedSet<PipelineStage> checks = new TreeSet<>();
		for (String categoryCode : new LinkedHashSet<>(categoryCodes)) {
			for (ServiceSummaryView service : activeServices(categoryCode)) {
				RequirementSetRow set = sets.get(service.riskTierCode());
				if (set != null) {
					checks.addAll(set.requiredStages());
				}
			}
		}
		return checks;
	}

	// Stage records and the satisfied-check rule

	Map<PipelineStage, StageRecordEntity> stagesOf(UUID providerId) {
		Map<PipelineStage, StageRecordEntity> byStage = new java.util.EnumMap<>(PipelineStage.class);
		this.stages.findByProviderId(providerId).forEach(record -> byStage.put(record.getStage(), record));
		return byStage;
	}

	/** The statuses of the documents the stages rest on. */
	Map<UUID, ProviderDocumentStatus> documentStatuses(Collection<StageRecordEntity> records) {
		Set<UUID> ids = records.stream()
			.map(StageRecordEntity::getDocumentId)
			.filter(java.util.Objects::nonNull)
			.collect(Collectors.toSet());
		if (ids.isEmpty()) {
			return Map.of();
		}
		return this.documents.findByIdIn(ids)
			.stream()
			.collect(Collectors.toMap(ProviderDocumentEntity::id, ProviderDocumentEntity::getStatus));
	}

	/**
	 * Whether a stage is satisfied now (provider.yaml, "Activation and eligibility"): its latest
	 * outcome is PASSED, its {@code validUntil} is today or later, and the document it rests on is
	 * not REVOKED. Compares stored data, so it never waits for a timer.
	 */
	static boolean satisfied(@Nullable StageRecordEntity record, Map<UUID, ProviderDocumentStatus> documentStatuses,
			LocalDate today) {
		if (record == null || record.getOutcome() != StageOutcome.PASSED) {
			return false;
		}
		if (record.getValidUntil() != null && record.getValidUntil().isBefore(today)) {
			return false;
		}
		UUID documentId = record.getDocumentId();
		return documentId == null || documentStatuses.get(documentId) != ProviderDocumentStatus.REVOKED;
	}

	List<String> activeCategoryCodes(UUID providerId) {
		return this.activations.findByProviderIdOrderByActivatedAtAscIdAsc(providerId)
			.stream()
			.filter(CategoryActivationEntity::isActive)
			.map(CategoryActivationEntity::getCategoryCode)
			.toList();
	}

	/**
	 * Stores the applicant's current stage (Q3): the earliest stage they still need that is not
	 * PASSED, out of APPLICATION, SCREENING_CALL, the checks of their categories and ACTIVATION.
	 * None once they are no longer an applicant.
	 */
	void refreshCurrentStage(ProviderEntity provider) {
		if (provider.getStatus() != ProviderStatus.APPLICANT) {
			provider.moveToStage(null);
			return;
		}
		SortedSet<PipelineStage> needed = neededStages(provider);
		Map<PipelineStage, StageRecordEntity> recorded = stagesOf(provider.id());
		provider.moveToStage(needed.stream()
			.filter(stage -> recorded.get(stage) == null || recorded.get(stage).getOutcome() != StageOutcome.PASSED)
			.findFirst()
			.orElse(null));
	}

	/**
	 * The stages an applicant needs, in pipeline order (Q3): APPLICATION, SCREENING_CALL, the checks
	 * of their applied and active categories, and ACTIVATION.
	 */
	SortedSet<PipelineStage> neededStages(ProviderEntity provider) {
		Set<String> categories = new LinkedHashSet<>(provider.getAppliedCategoryCodes());
		categories.addAll(activeCategoryCodes(provider.id()));
		SortedSet<PipelineStage> needed = new TreeSet<>(requiredChecks(categories));
		needed.add(PipelineStage.APPLICATION);
		needed.add(PipelineStage.SCREENING_CALL);
		needed.add(PipelineStage.ACTIVATION);
		return needed;
	}

	// Views

	static List<WithheldSection> withheldFromRecords(ProviderAccess access) {
		return access.viewVettingDetails() ? List.of() : List.of(WithheldSection.VETTING_DETAILS);
	}

	/**
	 * The record as the caller may see it. A response that includes vetting stage records or
	 * checks is recorded in the AuditLog as an access by {@code viewer} (none for backend callers).
	 */
	ProviderView view(ProviderEntity provider, ProviderAccess access, @Nullable Actor viewer) {
		UUID id = provider.id();
		List<ProviderZoneEntity> zoneRows = this.zones.findByProviderIdOrderByCreatedAtAscIdAsc(id);
		List<CategoryActivationEntity> activationRows = this.activations.findByProviderIdOrderByActivatedAtAscIdAsc(id);
		Map<PipelineStage, StageRecordEntity> recorded = stagesOf(id);
		Map<UUID, ProviderDocumentStatus> documentStatuses = documentStatuses(recorded.values());
		LocalDate today = today();

		Set<String> categories = new LinkedHashSet<>(provider.getAppliedCategoryCodes());
		activationRows.stream()
			.filter(CategoryActivationEntity::isActive)
			.forEach(activation -> categories.add(activation.getCategoryCode()));
		List<CheckView> checks = new ArrayList<>();
		for (PipelineStage stage : requiredChecks(categories)) {
			if (stage.isVetting() && !access.viewVettingDetails()) {
				continue;
			}
			StageRecordEntity record = recorded.get(stage);
			boolean satisfied = satisfied(record, documentStatuses, today);
			checks.add(new CheckView(stage, satisfied, satisfied ? record.getValidUntil() : null));
		}
		List<StageRecordView> stageViews = recorded.values()
			.stream()
			.filter(record -> access.viewVettingDetails() || !record.getStage().isVetting())
			.map(record -> new StageRecordView(record.getStage(), record.getOutcome(), record.getRecordedBy(),
					record.getRecordedAt(), record.getDocumentId(), record.getValidUntil(), record.getNote()))
			.toList();
		PipelineStage currentStage = provider.getCurrentStage();
		if (currentStage != null && currentStage.revealsVettingProgress() && !access.viewVettingDetails()) {
			currentStage = null;
		}
		boolean includesVetting = stageViews.stream().anyMatch(stage -> stage.stage().isVetting())
				|| checks.stream().anyMatch(check -> check.stage().isVetting())
				|| (currentStage != null && currentStage.revealsVettingProgress());
		if (includesVetting && viewer != null) {
			recordAccess(viewer, "provider.vetting-details.read", "provider.provider", id,
					Map.of("section", WithheldSection.VETTING_DETAILS.name()));
		}
		return new ProviderView(id, provider.getReference(), provider.getStatus(), provider.getStatusReason(),
				provider.getStatusChangedAt(), provider.getApplicationChannel(), provider.getAccountId(),
				provider.getFullName(), provider.getFirstName(), provider.getPhoneNumber(), provider.getLanguages(),
				provider.getYearsOfExperience(), provider.getAppliedCategoryCodes(),
				zoneIds(zoneRows, ProviderZoneEntity.Kind.PREFERRED), zoneIds(zoneRows, ProviderZoneEntity.Kind.COVERAGE),
				provider.hasHomeLocation(), provider.getHomeZoneId(), skillViews(this.skills.findByProviderIdOrderBySkillCodeAsc(id)),
				activationRows.stream().map(ProviderRecords::activationView).toList(), currentStage, stageViews, checks,
				withheldFromRecords(access), required(provider.getCreatedAt()), provider.getCreatedBy(),
				required(provider.getUpdatedAt()), provider.getVersion());
	}

	List<ProviderSummaryView> summaries(List<UUID> ids, ProviderAccess access) {
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<UUID, ProviderEntity> byId = this.providers.findAllById(ids)
			.stream()
			.collect(Collectors.toMap(ProviderEntity::id, Function.identity()));
		Map<UUID, List<String>> active = new LinkedHashMap<>();
		this.activations.findByProviderIdInOrderByActivatedAtAscIdAsc(ids)
			.stream()
			.filter(CategoryActivationEntity::isActive)
			.forEach(activation -> active.computeIfAbsent(activation.getProviderId(), key -> new ArrayList<>())
				.add(activation.getCategoryCode()));
		List<ProviderSummaryView> summaries = new ArrayList<>();
		for (UUID id : ids) {
			ProviderEntity provider = byId.get(id);
			if (provider == null) {
				continue;
			}
			PipelineStage stage = provider.getCurrentStage();
			if (stage != null && stage.revealsVettingProgress() && !access.viewVettingDetails()) {
				stage = null;
			}
			summaries.add(new ProviderSummaryView(id, provider.getReference(), provider.getStatus(), stage,
					provider.getFullName(), provider.getFirstName(), provider.getApplicationChannel(),
					provider.getAppliedCategoryCodes(), active.getOrDefault(id, List.of()), provider.getHomeZoneId(),
					required(provider.getCreatedAt())));
		}
		return summaries;
	}

	List<ProviderCandidateView> candidates(List<ProviderEntity> rows) {
		List<UUID> ids = rows.stream().map(ProviderEntity::id).toList();
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<String>> active = new LinkedHashMap<>();
		this.activations.findByProviderIdInOrderByActivatedAtAscIdAsc(ids)
			.stream()
			.filter(CategoryActivationEntity::isActive)
			.forEach(activation -> active.computeIfAbsent(activation.getProviderId(), key -> new ArrayList<>())
				.add(activation.getCategoryCode()));
		Map<UUID, List<ProviderCandidateView.Skill>> skillsHeld = new LinkedHashMap<>();
		this.skills.findByProviderIdInOrderBySkillCodeAsc(ids)
			.forEach(skill -> skillsHeld.computeIfAbsent(skill.getProviderId(), key -> new ArrayList<>())
				.add(new ProviderCandidateView.Skill(skill.getSkillCode(), skill.getCategoryCode(),
						skill.getCertificationLevel())));
		Map<UUID, List<UUID>> coverage = new LinkedHashMap<>();
		this.zones.findByProviderIdInOrderByCreatedAtAscIdAsc(ids)
			.stream()
			.filter(zone -> zone.getKind() == ProviderZoneEntity.Kind.COVERAGE)
			.forEach(zone -> coverage.computeIfAbsent(zone.getProviderId(), key -> new ArrayList<>())
				.add(zone.getCoverageZoneId()));
		return rows.stream()
			.map(provider -> new ProviderCandidateView(provider.id(), provider.getReference(), provider.getStatus(),
					provider.getFirstName(), provider.getLanguages(), provider.getYearsOfExperience(),
					active.getOrDefault(provider.id(), List.of()), skillsHeld.getOrDefault(provider.id(), List.of()),
					coverage.getOrDefault(provider.id(), List.of()), provider.getHomeZoneId()))
			.toList();
	}

	static List<ProviderSkillView> skillViews(List<ProviderSkillEntity> rows) {
		return rows.stream()
			.map(skill -> new ProviderSkillView(skill.getSkillCode(), skill.getCategoryCode(),
					skill.getCertificationLevel(), skill.getRecordedBy(), skill.getRecordedAt()))
			.toList();
	}

	static CategoryActivationView activationView(CategoryActivationEntity activation) {
		return new CategoryActivationView(activation.getCategoryCode(), activation.isActive(),
				activation.getActivatedBy(), activation.getActivatedAt(), activation.getDeactivatedBy(),
				activation.getDeactivatedAt(), activation.getDeactivationReason());
	}

	private static List<UUID> zoneIds(List<ProviderZoneEntity> rows, ProviderZoneEntity.Kind kind) {
		return rows.stream().filter(zone -> zone.getKind() == kind).map(ProviderZoneEntity::getCoverageZoneId).toList();
	}

	static <T> T required(@Nullable T value) {
		return java.util.Objects.requireNonNull(value);
	}

	// Transitions, history, audit and events

	/** Applies a transition, answering a rejection with 409 provider-state-conflict. */
	static <S extends Enum<S>, E extends Enum<E>, C> TransitionResult<S, E> apply(TransitionTable<S, E, C> table,
			S current, E event, Actor actor, C context) {
		try {
			return table.apply(current, event, actor, context);
		}
		catch (TransitionRejectedException rejection) {
			throw new ProviderStateConflictException(rejection);
		}
	}

	void recordCreated(String recordType, UUID recordId, Enum<?> initialStatus, String event, Actor actor,
			String source, @Nullable String reason) {
		this.history.recordTransition(StatusChange.created(recordType, recordId, MarketScope.require(), initialStatus,
				event, actor, source, reason, now()));
	}

	void recordTransition(String recordType, UUID recordId, TransitionResult<?, ?> result, String source,
			@Nullable String reason) {
		this.history.recordTransition(recordType, recordId, MarketScope.require(), result, source, reason, now());
	}

	/** Appends to the market's AuditLog. Details are codes, IDs and counts only, never personal data. */
	void recordAction(Actor actor, String action, String targetType, UUID targetId, Map<String, ?> details) {
		this.audit.append(new AuditRecord(actor, action, targetType, targetId.toString(), MarketScope.require(),
				details));
	}

	/** Records that a response includes withheld-by-default data (provider.yaml, "Audit"). */
	void recordAccess(Actor viewer, String action, String targetType, UUID targetId, Map<String, ?> details) {
		recordAction(viewer, action, targetType, targetId, details);
	}

	void publish(MarketEvent event) {
		this.events.publishEvent(event);
	}

	void publishStatusChanged(UUID providerId, ProviderStatus from, ProviderStatus to) {
		publish(new ProviderStatusChanged(UuidV7.next(), MarketScope.require(), providerId, from, to));
	}

	/** Publishes ProviderEligibilityChanged when the provider can be eligible for work at all. */
	void publishEligibilityChanged(ProviderEntity provider) {
		if (EnumSet.of(ProviderStatus.ACTIVE, ProviderStatus.SUSPENDED).contains(provider.getStatus())) {
			publish(new ProviderEligibilityChanged(UuidV7.next(), MarketScope.require(), provider.id()));
		}
	}

	Optional<ProviderEntity> findOptional(UUID providerId) {
		return this.providers.findById(providerId);
	}

}
