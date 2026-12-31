package com.homeservice.api.provider;

import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The certification level a provider record holds for a skill, as the training module's awards
 * set it (training.yaml "MODULE OWNERSHIP", provider.yaml Q7). Called in the training module's
 * transaction, so an award, a revocation or an expiry and the level it sets commit together; the
 * record is locked and its version bumped, as every change of the record is, and the change is in
 * the AuditLog with the award it comes from. Works in the caller's market scope.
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

	private final ProviderRecords records;

	private final ProviderSkillRepository skills;

	private final EntityManager entityManager;

	ProviderCertifications(ProviderRecords records, ProviderSkillRepository skills, EntityManager entityManager) {
		this.records = records;
		this.skills = skills;
		this.entityManager = entityManager;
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
	 * Sets the provider's level for the skill to exactly {@code levelCode}, or to no level, after a
	 * revocation or an expiry (Q7 placeholder: from training's ACTIVE awards, even when staff had
	 * set it directly). Lowering is never refused, whatever the record's status: a level that rests
	 * on a revoked award must not stay. A skill the record does not hold is added only for a level.
	 * @param levelCode the level, or null for none
	 * @return whether the record's level changed
	 * @throws IllegalArgumentException for a level that is not one of the skill's
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean setTrainingLevel(UUID providerId, String skillCode, @Nullable String levelCode, UUID awardId) {
		MarketScope.require();
		ProviderEntity provider = lock(providerId);
		Optional<ProviderSkillEntity> held = held(providerId, skillCode);
		if (levelCode == null) {
			if (held.isEmpty() || held.get().getCertificationLevel() == null) {
				return false;
			}
			held.get().changeLevel(null, ProviderActor.SYSTEM, this.records.now());
			applied(provider, skillCode, null, awardId);
			return true;
		}
		SkillDefinitionRow definition = definition(skillCode);
		if (rank(definition, levelCode) < 0) {
			throw new IllegalArgumentException("Level " + levelCode + " is not a level of skill " + skillCode);
		}
		if (held.isEmpty()) {
			add(provider, definition, levelCode);
		}
		else if (Objects.equals(held.get().getCertificationLevel(), levelCode)) {
			return false;
		}
		else {
			held.get().changeLevel(levelCode, ProviderActor.SYSTEM, this.records.now());
		}
		applied(provider, skillCode, levelCode, awardId);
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
