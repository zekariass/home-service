package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.provider.StageOutcomeLifecycle.State;
import com.homeservice.api.provider.persistence.CategoryActivationEntity;
import com.homeservice.api.provider.persistence.CategoryActivationRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentEntity;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries.RequirementSetRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SkillDefinitionRow;
import com.homeservice.api.provider.persistence.ProviderSkillEntity;
import com.homeservice.api.provider.persistence.ProviderSkillRepository;
import com.homeservice.api.provider.persistence.StageRecordEntity;
import com.homeservice.api.provider.persistence.StageRecordRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The recruitment pipeline of a provider record (Design §7.3): stage outcomes with who and when,
 * skills and certification levels, and activation and deactivation of categories. Each change
 * locks the record and bumps its {@code lockVersion}.
 */
@Service
public class ProviderPipelineService {

	private final StageRecordRepository stages;

	private final ProviderSkillRepository skills;

	private final CategoryActivationRepository activations;

	private final ProviderDocumentRepository documents;

	private final ProviderRecords records;

	private final DocumentTransitions documentTransitions;

	private final ProviderTransitions transitions;

	private final VettingProcessing vettingProcessing;

	ProviderPipelineService(StageRecordRepository stages, ProviderSkillRepository skills,
			CategoryActivationRepository activations, ProviderDocumentRepository documents, ProviderRecords records,
			DocumentTransitions documentTransitions, ProviderTransitions transitions, VettingProcessing vettingProcessing) {
		this.stages = stages;
		this.skills = skills;
		this.activations = activations;
		this.documents = documents;
		this.records = records;
		this.documentTransitions = documentTransitions;
		this.transitions = transitions;
		this.vettingProcessing = vettingProcessing;
	}

	/**
	 * Records PASSED or FAILED for a stage (provider.yaml recordProviderStageOutcome). The document
	 * stages pass only on the provider's VERIFIED document of their kind, whose {@code expiresOn}
	 * becomes the stage's {@code validUntil}. A {@code documentId}, with either outcome, must name a
	 * document of this provider (422 {@code unknown_document}). The body rules (a note for FAILED,
	 * a document for passing a document stage, none for other stages) are the caller's, checked
	 * before.
	 * @throws ProviderStateConflictException unless the provider is APPLICANT, ACTIVE or SUSPENDED,
	 * or the stage outcome table has no row for the change
	 * @throws ProviderActionForbiddenException for a stage the access does not cover
	 * @throws ProviderInvalidInputException {@code note_required}, {@code unknown_document},
	 * {@code document_not_verified} or {@code vetting_processing_disabled}
	 */
	@Transactional
	public ProviderView recordStageOutcome(UUID providerId, long lockVersion, PipelineStage stage,
			StageOutcome outcome, @Nullable UUID documentId, @Nullable String note, Actor actor,
			ProviderAccess access) {
		if (!stage.isRecordable()) {
			throw new IllegalArgumentException(stage + " is recorded by the system");
		}
		if (!access.mayRecord(stage)) {
			throw new ProviderActionForbiddenException(
					stage.isVetting() ? "provider.manage-vetting" : "provider.manage-pipeline");
		}
		ProviderEntity provider = this.records.lockForChange(providerId, lockVersion);
		boolean recordOpen = provider.getStatus().isInPipelineOrActive();
		if (!recordOpen) {
			throw new ProviderStateConflictException("Stages are not recorded for a " + provider.getStatus() + " record");
		}
		Optional<StageRecordEntity> existing = this.stages.findByProviderIdAndStage(providerId, stage);
		State from = existing.map(record -> State.of(record.getOutcome())).orElse(State.NOT_RECORDED);
		// The row and the actor first: a change the table has no row for is 409 before the body rules.
		ProviderRecords.apply(StageOutcomeLifecycle.TABLE, from, StageOutcomeLifecycle.Event.of(outcome), actor,
				StageOutcomeLifecycle.Context.READY);
		List<InputError> errors = new ArrayList<>();
		boolean processingAllowed = !stage.isVetting() || this.vettingProcessing.enabled();
		if (!processingAllowed) {
			errors.add(new InputError("/stage", "vetting_processing_disabled"));
		}
		if (existing.isPresent() && (note == null || note.isBlank())) {
			errors.add(new InputError("/note", "note_required"));
		}
		ProviderDocumentEntity document = (documentId == null) ? null
				: this.documents.findById(documentId)
					.filter(candidate -> candidate.getProviderId().equals(providerId))
					.orElse(null);
		if (documentId != null && document == null) {
			errors.add(new InputError("/documentId", "unknown_document"));
		}
		boolean documentVerified = true;
		LocalDate validUntil = null;
		if (outcome == StageOutcome.PASSED && stage.documentKind().isPresent()) {
			documentVerified = document != null && document.getKind() == stage.documentKind().get()
					&& document.getStatus() == ProviderDocumentStatus.VERIFIED;
			if (documentVerified) {
				validUntil = document.getExpiresOn();
			}
			else if (documentId == null || document != null) {
				errors.add(new InputError("/documentId", "document_not_verified"));
			}
		}
		ProviderService.throwIfAny(errors);
		UUID previousDocument = existing.filter(record -> record.getOutcome() == StageOutcome.PASSED)
			.map(StageRecordEntity::getDocumentId)
			.orElse(null);
		// Its effect publishes ProviderEligibilityChanged.
		this.transitions.recordStage(provider, stage, outcome, actor,
				new StageOutcomeLifecycle.Context(recordOpen, access.mayRecord(stage) && processingAllowed,
						documentVerified),
				documentId, validUntil, note, ProviderRecords.STAFF_SOURCE);
		if (previousDocument != null
				&& (outcome != StageOutcome.PASSED || !previousDocument.equals(documentId))) {
			this.documentTransitions.releaseTimersIfUnused(previousDocument);
		}
		if (stage.isVetting()) {
			// Who recorded which vetting stage, never its outcome or note (health data, §16).
			this.records.recordAction(actor, "provider.vetting-outcome.recorded", ProviderLifecycle.RECORD_TYPE,
					providerId, Map.of("stage", stage.name()));
		}
		this.records.refreshCurrentStage(provider);
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

	/**
	 * Replaces the provider's skills. A skill whose level is unchanged keeps who recorded it and
	 * when. Skills and levels must be the market's (Q7, Q8).
	 */
	@Transactional
	public ProviderView replaceSkills(UUID providerId, long lockVersion, List<SkillEntry> entries,
			@Nullable String note, Actor actor, ProviderAccess access) {
		if (!access.managePipeline()) {
			throw new ProviderActionForbiddenException("provider.manage-pipeline");
		}
		ProviderEntity provider = this.records.lockForChange(providerId, lockVersion);
		if (!provider.getStatus().isInPipelineOrActive()) {
			throw new ProviderStateConflictException("Skills are not recorded for a " + provider.getStatus() + " record");
		}
		Map<String, SkillDefinitionRow> definitions = this.records.skillDefinitions()
			.stream()
			.collect(Collectors.toMap(SkillDefinitionRow::code, definition -> definition));
		List<InputError> errors = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < entries.size(); i++) {
			SkillEntry entry = entries.get(i);
			SkillDefinitionRow definition = definitions.get(entry.code());
			if (definition == null) {
				errors.add(new InputError("/skills/" + i + "/code", "unknown_skill"));
			}
			else if (entry.certificationLevel() != null && definition.levels()
				.stream()
				.noneMatch(level -> level.code().equals(entry.certificationLevel()))) {
				errors.add(new InputError("/skills/" + i + "/certificationLevel", "unknown_certification_level"));
			}
			if (!seen.add(entry.code())) {
				errors.add(new InputError("/skills/" + i + "/code", "duplicate_skill"));
			}
		}
		ProviderService.throwIfAny(errors);
		ProviderActor recorder = ProviderActor.of(actor);
		Map<String, ProviderSkillEntity> current = new LinkedHashMap<>();
		this.skills.findByProviderIdOrderBySkillCodeAsc(providerId).forEach(skill -> current.put(skill.getSkillCode(), skill));
		for (ProviderSkillEntity skill : current.values()) {
			if (!seen.contains(skill.getSkillCode())) {
				this.skills.delete(skill);
			}
		}
		for (SkillEntry entry : entries) {
			ProviderSkillEntity skill = current.get(entry.code());
			if (skill == null) {
				this.skills.save(new ProviderSkillEntity(providerId, entry.code(),
						definitions.get(entry.code()).categoryCode(), entry.certificationLevel(), recorder,
						this.records.now()));
			}
			else if (!java.util.Objects.equals(skill.getCertificationLevel(), entry.certificationLevel())) {
				skill.changeLevel(entry.certificationLevel(), recorder, this.records.now());
			}
		}
		this.records.recordAction(actor, "provider.skills.replaced", ProviderLifecycle.RECORD_TYPE, providerId,
				Map.of("skills", entries.stream().map(SkillEntry::code).toList()));
		this.records.publishEligibilityChanged(provider);
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

	/**
	 * Activates the provider for categories (Design §7.3 step 9): an APPLICANT becomes ACTIVE, with
	 * ACTIVATION recorded PASSED; an ACTIVE provider gains the categories; a category already
	 * active is left as it is. Each category needs SCREENING_CALL passed, every check its active
	 * services' risk tiers require, and a skill of the category; a tier that needs vetting approval
	 * also needs {@code provider.manage-vetting}.
	 * OPEN-QUESTION (P1.B0-C, Q4; https://github.com/zekariass/home-service/pull/44): which checks
	 * each tier needs, and whether SCREENING_CALL is required, are illustrative; a tier with no
	 * requirement set in the market is refused ({@code requirements_not_configured}).
	 */
	@Transactional
	public ProviderView activateCategories(UUID providerId, long lockVersion, List<String> categoryCodes,
			@Nullable String note, Actor actor, ProviderAccess access) {
		if (!access.managePipeline()) {
			throw new ProviderActionForbiddenException("provider.manage-pipeline");
		}
		ProviderEntity provider = this.records.lockForChange(providerId, lockVersion);
		boolean activates = provider.getStatus() != ProviderStatus.ACTIVE;
		if (activates) {
			// APPLICANT activates; every other status, or another actor, is refused by the table
			// (409) before the requirements are checked (422).
			ProviderRecords.apply(ProviderLifecycle.TABLE, provider.getStatus(), ProviderLifecycle.Event.ACTIVATE, actor,
					ProviderLifecycle.Context.READY);
		}
		Map<String, RequirementSetRow> sets = this.records.requirementSets();
		Map<PipelineStage, StageRecordEntity> recorded = this.records.stagesOf(providerId);
		Map<UUID, ProviderDocumentStatus> documentStatuses = this.records.documentStatuses(recorded.values());
		LocalDate today = this.records.today();
		Set<String> skillCategories = this.skills.findByProviderIdOrderBySkillCodeAsc(providerId)
			.stream()
			.map(ProviderSkillEntity::getCategoryCode)
			.collect(Collectors.toSet());
		List<InputError> errors = new ArrayList<>();
		boolean needsVettingApproval = false;
		for (int i = 0; i < categoryCodes.size(); i++) {
			String categoryCode = categoryCodes.get(i);
			String pointer = "/categoryCodes/" + i;
			if (!this.records.isActiveCategory(categoryCode)) {
				errors.add(new InputError(pointer, "unknown_category"));
				continue;
			}
			SortedSet<PipelineStage> needed = new TreeSet<>();
			needed.add(PipelineStage.SCREENING_CALL);
			for (ServiceSummaryView service : this.records.activeServices(categoryCode)) {
				RequirementSetRow set = sets.get(service.riskTierCode());
				if (set == null) {
					errors.add(new InputError(pointer, "requirements_not_configured"));
					continue;
				}
				needed.addAll(set.requiredStages());
				needsVettingApproval |= set.vettingApprovalRequired();
			}
			if (needed.stream().anyMatch(stage -> !ProviderRecords.satisfied(recorded.get(stage), documentStatuses, today))) {
				errors.add(new InputError(pointer, "stage_not_satisfied"));
			}
			if (!skillCategories.contains(categoryCode)) {
				errors.add(new InputError(pointer, "skill_missing"));
			}
		}
		if (needsVettingApproval && !access.manageVetting()) {
			throw new ProviderActionForbiddenException("provider.manage-vetting");
		}
		List<InputError> missing = errors.stream().distinct().toList();
		ProviderService.throwIfAny(missing);
		ProviderActor activator = ProviderActor.of(actor);
		Set<String> alreadyActive = new HashSet<>(this.records.activeCategoryCodes(providerId));
		List<String> added = new ArrayList<>();
		for (String categoryCode : ProviderService.distinct(categoryCodes)) {
			if (alreadyActive.add(categoryCode)) {
				this.activations.save(new CategoryActivationEntity(providerId, categoryCode, activator,
						this.records.now()));
				added.add(categoryCode);
			}
		}
		if (activates) {
			// The effects pass ACTIVATION (which publishes ProviderEligibilityChanged) and publish
			// ProviderStatusChanged.
			this.transitions.changeStatus(provider, ProviderLifecycle.Event.ACTIVATE, actor,
					new ProviderLifecycle.Context(missing.isEmpty()), ProviderRecords.STAFF_SOURCE, null);
		}
		else if (!added.isEmpty()) {
			this.records.publishEligibilityChanged(provider);
		}
		this.records.recordAction(actor, "provider.categories.activated", ProviderLifecycle.RECORD_TYPE, providerId,
				Map.of("categoryCodes", added));
		this.records.refreshCurrentStage(provider);
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

	/**
	 * Ends the provider's activation for a category, with an internal reason, and publishes
	 * {@link ProviderCategoryDeactivated}. The provider stays ACTIVE (Q2).
	 * @throws ProviderStateConflictException if the provider is not active for the category
	 */
	@Transactional
	public ProviderView deactivateCategory(UUID providerId, String categoryCode, long lockVersion, String reason,
			Actor actor, ProviderAccess access) {
		if (!access.managePipeline()) {
			throw new ProviderActionForbiddenException("provider.manage-pipeline");
		}
		ProviderEntity provider = this.records.lockForChange(providerId, lockVersion);
		CategoryActivationEntity activation = this.activations.findByProviderIdOrderByActivatedAtAscIdAsc(providerId)
			.stream()
			.filter(entry -> entry.isActive() && entry.getCategoryCode().equals(categoryCode))
			.findFirst()
			.orElseThrow(() -> new ProviderStateConflictException("Not active for the category"));
		activation.deactivate(ProviderActor.of(actor), this.records.now(), reason);
		this.records.recordAction(actor, "provider.category.deactivated", ProviderLifecycle.RECORD_TYPE, providerId,
				Map.of("categoryCode", categoryCode));
		this.records.publish(new ProviderCategoryDeactivated(UuidV7.next(), MarketScope.require(), providerId,
				categoryCode));
		this.records.flush();
		return this.records.view(provider, access, actor);
	}

}
