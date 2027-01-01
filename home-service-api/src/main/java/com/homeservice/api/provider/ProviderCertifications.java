package com.homeservice.api.provider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries.LevelRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SkillDefinitionRow;
import com.homeservice.api.provider.persistence.ProviderSkillEntity;
import com.homeservice.api.provider.persistence.ProviderSkillRepository;
import com.homeservice.api.provider.persistence.StageRecordRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The certification level a provider record holds for a skill, as the training module's awards
 * set it (training.yaml "MODULE OWNERSHIP", provider.yaml Q7). Called in the training module's
 * transaction, so an award, a revocation or an expiry and the level it sets commit together; the
 * record is locked and its version bumped, as every change of the record is, and the change is in
 * the AuditLog with the award it comes from. Works in the caller's market scope. The caller locks
 * the provider record (through either method) before it appends to the AuditLog itself, as the
 * provider module does: the record's row, then the market's AuditLog chain.
 * <p>
 * The provider module never depends on training: training calls this, and this knows nothing of
 * awards beyond the ID it records. Staff still set levels directly ({@code replaceProviderSkills},
 * Q7 placeholder: both stay).
 */
@Service
public class ProviderCertifications {

	/** The system actor of level changes that come from training's awards. */
	static final Actor TRAINING = Actor.system("training");

	static final String LEVEL_APPLIED_ACTION = "provider.skills.training-level-applied";

	static final String TRAINING_PASSED_ACTION = "provider.stage.training-passed";

	/** The status-history source of what the training module records. */
	static final String TRAINING_SOURCE = "training-module";

	private final ProviderRecords records;

	private final ProviderSkillRepository skills;

	private final StageRecordRepository stages;

	private final ProviderTransitions transitions;

	private final EntityManager entityManager;

	ProviderCertifications(ProviderRecords records, ProviderSkillRepository skills, StageRecordRepository stages,
			ProviderTransitions transitions, EntityManager entityManager) {
		this.records = records;
		this.skills = skills;
		this.stages = stages;
		this.transitions = transitions;
		this.entityManager = entityManager;
	}

	/**
	 * Records the TRAINING stage as PASSED by the system, when the training module finds the required
	 * modules and sign-offs complete (training.yaml, TRAINING stage; training Q8, decided by the owner
	 * on 2026-12-31: "automatic once the required modules and sign-offs are complete"). Only a stage
	 * not yet recorded, of an APPLICANT, ACTIVE or SUSPENDED record: a TRAINING outcome staff recorded,
	 * PASSED or FAILED, is left to staff. Through the stage outcome table, with its history, the
	 * AuditLog entry with the award it comes from, and {@link ProviderEligibilityChanged}. Idempotent:
	 * a second call does nothing. Only the training module calls it, in the transaction of the award
	 * that completed the training; staff record the stage through {@code recordProviderStageOutcome}.
	 * @param awardId the training award that completed the training, for the AuditLog
	 * @return whether the stage was recorded
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean passTrainingStage(UUID providerId, UUID awardId) {
		MarketScope.require();
		ProviderEntity provider = this.records.lock(providerId);
		if (!provider.getStatus().isInPipelineOrActive()
				|| this.stages.findByProviderIdAndStage(providerId, PipelineStage.TRAINING).isPresent()) {
			return false;
		}
		this.entityManager.lock(provider, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
		// Its side effect publishes ProviderEligibilityChanged.
		this.transitions.recordStage(provider, PipelineStage.TRAINING, StageOutcome.PASSED, TRAINING,
				StageOutcomeLifecycle.Context.READY, null, null, null, TRAINING_SOURCE);
		this.records.recordAction(TRAINING, TRAINING_PASSED_ACTION, ProviderLifecycle.RECORD_TYPE, providerId,
				Map.of("awardId", awardId.toString()));
		this.records.refreshCurrentStage(provider);
		this.records.flush();
		return true;
	}

	/**
	 * Raises the provider's level for the skill to {@code levelCode} when it is higher than the
	 * level the record holds (by the skill's configured order, lowest first), or when the record
	 * holds the skill without a level; never lowers it. A skill the record does not hold is added
	 * at that level, for an open record (Q7 placeholder).
	 * @param awardId the training award the level comes from, for the AuditLog
	 * @return whether the record's level changed
	 * @throws IllegalArgumentException for a skill or level that is not the market's
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean raiseTrainingLevel(UUID providerId, String skillCode, String levelCode, UUID awardId) {
		MarketScope.require();
		SkillDefinitionRow definition = definition(skillCode);
		int raised = rank(definition, levelCode);
		if (raised < 0) {
			throw new IllegalArgumentException("Level " + levelCode + " is not a level of skill " + skillCode);
		}
		ProviderEntity provider = lock(providerId);
		Optional<ProviderSkillEntity> held = held(providerId, skillCode);
		if (held.isEmpty()) {
			if (!provider.getStatus().isOpen()) {
				return false;
			}
			add(provider, definition, levelCode);
		}
		else {
			String current = held.get().getCertificationLevel();
			if (current != null && rank(definition, current) >= raised) {
				return false;
			}
			held.get().changeLevel(levelCode, ProviderActor.SYSTEM, this.records.now());
		}
		applied(provider, skillCode, levelCode, awardId);
		return true;
	}

	/**
	 * Lowers the provider's level for the skill to {@code ceiling} when it is above it, after a
	 * revocation or an expiry; never raises it, and never adds a skill. The level becomes the lower
	 * of the level the record holds and the ceiling, the highest level of training's remaining ACTIVE
	 * awards: a level that rests on an ended award does not stay, and one that staff lowered is not
	 * raised again by an award ending.
	 * <p>
	 * OPEN-QUESTION (P1.T0-C, Q7; https://github.com/zekariass/home-service/pull/94): how training's
	 * awards and the levels staff set directly combine is not settled. Conservative placeholder: an
	 * award ending only ever lowers. Lowering is never refused, whatever the record's status. A held
	 * level that is no longer one of the skill's configured levels is replaced by the ceiling, which
	 * an ACTIVE award backs.
	 * @param ceiling the highest level the record may keep, or null for none
	 * @return whether the record's level changed
	 * @throws IllegalArgumentException for a ceiling that is not one of the skill's levels
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean lowerTrainingLevel(UUID providerId, String skillCode, @Nullable String ceiling, UUID awardId) {
		MarketScope.require();
		@Nullable SkillDefinitionRow definition = null;
		if (ceiling != null) {
			definition = definition(skillCode);
			if (rank(definition, ceiling) < 0) {
				throw new IllegalArgumentException("Level " + ceiling + " is not a level of skill " + skillCode);
			}
		}
		ProviderEntity provider = lock(providerId);
		Optional<ProviderSkillEntity> held = held(providerId, skillCode);
		String current = held.map(ProviderSkillEntity::getCertificationLevel).orElse(null);
		if (current == null) {
			return false;
		}
		if (definition != null && ceiling != null) {
			int currentRank = rank(definition, current);
			if (currentRank >= 0 && currentRank <= rank(definition, ceiling)) {
				return false;
			}
		}
		held.orElseThrow().changeLevel(ceiling, ProviderActor.SYSTEM, this.records.now());
		applied(provider, skillCode, ceiling, awardId);
		return true;
	}

	private ProviderEntity lock(UUID providerId) {
		ProviderEntity provider = this.records.lock(providerId);
		this.entityManager.lock(provider, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
		return provider;
	}

	private Optional<ProviderSkillEntity> held(UUID providerId, String skillCode) {
		return this.skills.findByProviderIdOrderBySkillCodeAsc(providerId)
			.stream()
			.filter(skill -> skill.getSkillCode().equals(skillCode))
			.findFirst();
	}

	private void add(ProviderEntity provider, SkillDefinitionRow definition, String levelCode) {
		this.skills.save(new ProviderSkillEntity(provider.id(), definition.code(), definition.categoryCode(), levelCode,
				ProviderActor.SYSTEM, this.records.now()));
	}

	private void applied(ProviderEntity provider, String skillCode, @Nullable String levelCode, UUID awardId) {
		this.records.recordAction(TRAINING, LEVEL_APPLIED_ACTION, ProviderLifecycle.RECORD_TYPE, provider.id(),
				Map.of("skillCode", skillCode, "levelCode", (levelCode != null) ? levelCode : "none", "awardId",
						awardId.toString()));
		this.records.publishEligibilityChanged(provider);
		this.records.flush();
	}

	private SkillDefinitionRow definition(String skillCode) {
		return this.records.skillDefinitions()
			.stream()
			.filter(definition -> definition.code().equals(skillCode))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("Skill " + skillCode + " is not the market's"));
	}

	private static int rank(SkillDefinitionRow definition, String levelCode) {
		List<String> codes = definition.levels().stream().map(LevelRow::code).toList();
		return codes.indexOf(levelCode);
	}

}
