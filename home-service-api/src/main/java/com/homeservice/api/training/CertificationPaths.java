package com.homeservice.api.training;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderRequirementsView.CertificationLevel;
import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.training.persistence.CertificationPathEntity;
import com.homeservice.api.training.persistence.CertificationPathRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingSettingsEntity;
import com.homeservice.api.training.persistence.TrainingSettingsRepository;
import com.homeservice.api.training.persistence.TrainingModuleRepository;
import com.homeservice.api.training.persistence.TrainingModuleVersionEntity;
import com.homeservice.api.training.persistence.TrainingModuleVersionRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The market's certification paths as the rest of the module reads them: each skill's configured
 * levels (the provider module's skill definitions, lowest first) with what the stored path says
 * each requires. A level the path does not name, or names with no modules, is never awarded by
 * training; a stored level that is no longer one of the skill's is ignored. Works in the caller's
 * market scope and transaction.
 */
@Component
class CertificationPaths {

	private static final Logger LOGGER = LoggerFactory.getLogger(CertificationPaths.class);

	private static final JsonMapper MAPPER = JsonMapper.builder()
		.changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
		.build();

	private final CertificationPathRepository paths;

	private final ProviderEligibilityService providers;

	private final TrainingModuleRepository modules;

	private final TrainingModuleVersionRepository versions;

	private final MarketService markets;

	private final TrainingSettingsRepository settings;

	private final EntityManager entityManager;

	CertificationPaths(CertificationPathRepository paths, ProviderEligibilityService providers,
			TrainingModuleRepository modules, TrainingModuleVersionRepository versions, MarketService markets,
			TrainingSettingsRepository settings, EntityManager entityManager) {
		this.paths = paths;
		this.providers = providers;
		this.modules = modules;
		this.versions = versions;
		this.markets = markets;
		this.settings = settings;
		this.entityManager = entityManager;
	}

	/** The market's skills, in their configured order. */
	List<SkillDefinition> skills() {
		return this.providers.requirements().skills();
	}

	Optional<SkillDefinition> skill(String skillCode) {
		return skills().stream().filter(skill -> skill.code().equals(skillCode)).findFirst();
	}

	/** Every skill's path, in the skills' configured order; skills without a stored path have none. */
	List<Path> all() {
		return all(this.paths.findAllByOrderBySkillCodeAsc());
	}

	/**
	 * Every skill's path as {@link #all()}, read with a share lock for the transaction, for awarding:
	 * a path change being approved (which holds its path's row until it commits) is waited for, so an
	 * award is never made under a path that an approval has already replaced and looked past (Q14).
	 */
	List<Path> allForAwarding() {
		List<CertificationPathEntity> locked = this.paths.findAllForShare();
		locked.forEach(this.entityManager::refresh);
		return all(locked);
	}

	private List<Path> all(List<CertificationPathEntity> found) {
		Map<String, CertificationPathEntity> stored = found.stream()
			.collect(Collectors.toMap(CertificationPathEntity::getSkillCode, Function.identity()));
		return skills().stream().map(skill -> path(skill, stored.get(skill.code()))).toList();
	}

	/** One skill's path as {@link #allForAwarding()} reads it. */
	Optional<Path> forAwarding(String skillCode) {
		return allForAwarding().stream().filter(path -> path.skill().code().equals(skillCode)).findFirst();
	}

	/** The skill's path, or an empty one (version 0) when none is stored. */
	Path path(SkillDefinition skill, @Nullable CertificationPathEntity stored) {
		return new Path(skill, stored, levels(skill, (stored == null) ? "[]" : stored.getLevels()));
	}

	/** Every configured level of the skill, lowest first, with what the stored levels JSON requires. */
	static List<Level> levels(SkillDefinition skill, String json) {
		Map<String, StoredLevel> byCode = new LinkedHashMap<>();
		for (StoredLevel level : read(json)) {
			byCode.put(level.levelCode(), level);
		}
		List<Level> levels = new ArrayList<>();
		Set<UUID> cumulative = new LinkedHashSet<>();
		for (CertificationLevel level : skill.certificationLevels()) {
			StoredLevel entry = byCode.get(level.code());
			List<UUID> required = (entry == null) ? List.of() : entry.requiredModuleIds();
			cumulative.addAll(required);
			levels.add(new Level(level, required, List.copyOf(cumulative),
					(entry == null) ? null : entry.validForMonths()));
		}
		return levels;
	}

	/**
	 * Q12, decided ("Amharic and English for every required module"): the market's
	 * {@code certificationLanguages} training setting, not its UI languages, so a language the
	 * market adds for its apps does not stop every module counting. Empty when the setting is not
	 * configured, or names a language the market does not support (a configuration fault): then no
	 * module counts (fail closed).
	 */
	Optional<Set<String>> certificationLanguages() {
		List<String> configured = this.settings.findCurrent()
			.map(TrainingSettingsEntity::getCertificationLanguages)
			.orElse(null);
		if (configured == null || configured.isEmpty()) {
			return Optional.empty();
		}
		Set<String> supported = this.markets.currentMarket()
			.languages()
			.stream()
			.map(LanguageView::code)
			.collect(Collectors.toSet());
		if (!supported.containsAll(configured)) {
			LOGGER.warn("The training setting certificationLanguages names a language the market does not support;"
					+ " no module counts for certification until it is corrected");
			return Optional.empty();
		}
		return Optional.of(Set.copyOf(configured));
	}

	/**
	 * Q12, decided: the modules, of those given, that count for certification: their current
	 * version is offered in every certification language of the market, and a native speaker's
	 * review of each of them is recorded on it. A module never published, or unknown, does not
	 * count, and none counts while the market has no valid certification languages.
	 * <p>
	 * OPEN-QUESTION (Q12, https://github.com/zekariass/home-service/pull/94): versions published before
	 * reviews were recorded (migration V20270102_0700) have none, so those modules stop counting for
	 * new awards until they are republished with reviews; existing awards stay. Placeholder: fail
	 * closed, as the decision requires a recorded review.
	 */
	Set<UUID> counting(Collection<UUID> moduleIds) {
		Optional<Set<String>> certification = certificationLanguages();
		if (moduleIds.isEmpty() || certification.isEmpty()) {
			return Set.of();
		}
		Set<String> languages = certification.get();
		Set<UUID> counting = new HashSet<>();
		for (TrainingModuleVersionEntity version : this.versions.findCurrentVersions(Set.copyOf(moduleIds))) {
			if (version.reviewedLanguages().containsAll(languages)
					&& ContentCodec.read(version.getContent()).languages().containsAll(languages)) {
				counting.add(version.getModuleId());
			}
		}
		return counting;
	}

	/** The certification levels whose path entry requires the module, by skill and level order. */
	List<CertificationLevelRef> requiredBy(UUID moduleId) {
		List<CertificationLevelRef> refs = new ArrayList<>();
		for (Path path : all()) {
			for (Level level : path.levels()) {
				if (level.requiredModuleIds().contains(moduleId)) {
					refs.add(new CertificationLevelRef(path.skill().code(), level.level().code()));
				}
			}
		}
		return refs;
	}

	/**
	 * Modules as other records name them: code, status and the names of the current version (of
	 * the draft before the first publication), in the order of the IDs given.
	 */
	Map<UUID, TrainingModuleRefView> moduleRefs(Collection<UUID> moduleIds) {
		if (moduleIds.isEmpty()) {
			return Map.of();
		}
		List<UUID> ids = List.copyOf(new LinkedHashSet<>(moduleIds));
		Map<UUID, TrainingModuleEntity> found = this.modules.findAllById(ids)
			.stream()
			.collect(Collectors.toMap(TrainingModuleEntity::id, Function.identity()));
		Map<UUID, TrainingModuleVersionEntity> current = this.versions.findCurrentVersions(found.keySet())
			.stream()
			.collect(Collectors.toMap(TrainingModuleVersionEntity::getModuleId, Function.identity()));
		Map<UUID, TrainingModuleRefView> refs = new LinkedHashMap<>();
		for (UUID id : ids) {
			TrainingModuleEntity module = found.get(id);
			if (module == null) {
				continue;
			}
			TrainingModuleVersionEntity version = current.get(id);
			TrainingModuleContent content = ContentCodec
				.read((version == null) ? module.getDraftContent() : version.getContent());
			refs.put(id, new TrainingModuleRefView(id, module.getCode(), content.names(), module.getStatus()));
		}
		return refs;
	}

	static List<TrainingText> names(List<LocalizedName> names) {
		return names.stream().map(name -> new TrainingText(name.languageCode(), name.name())).toList();
	}

	static CertificationLevelView level(CertificationLevel level) {
		return new CertificationLevelView(level.code(), names(level.names()));
	}

	/** A level of the skill by code, or one without names for a code that is not configured. */
	static CertificationLevelView level(SkillDefinition skill, String levelCode) {
		return skill.certificationLevels()
			.stream()
			.filter(level -> level.code().equals(levelCode))
			.findFirst()
			.map(CertificationPaths::level)
			.orElseGet(() -> new CertificationLevelView(levelCode, List.of()));
	}

	/** The level's position in the skill's configured order, lowest first; -1 if it is not one. */
	static int rank(SkillDefinition skill, @Nullable String levelCode) {
		if (levelCode == null) {
			return -1;
		}
		List<String> codes = skill.certificationLevels().stream().map(CertificationLevel::code).toList();
		return codes.indexOf(levelCode);
	}

	static String write(List<CertificationPathLevelInput> levels) {
		return MAPPER.writeValueAsString(levels.stream()
			.map(level -> new StoredLevel(level.levelCode(), level.requiredModuleIds(), level.validForMonths()))
			.toList());
	}

	static List<StoredLevel> read(String json) {
		return MAPPER.readValue(json, new TypeReference<List<StoredLevel>>() {
		});
	}

	static String writeIds(Collection<UUID> ids) {
		return MAPPER.writeValueAsString(ids.stream().map(UUID::toString).sorted().toList());
	}

	static List<UUID> readIds(String json) {
		return MAPPER.readValue(json, new TypeReference<List<String>>() {
		}).stream().map(UUID::fromString).toList();
	}

	/** A level as stored in a path's JSON document. */
	record StoredLevel(String levelCode, List<UUID> requiredModuleIds, @Nullable Integer validForMonths) {

		StoredLevel {
			requiredModuleIds = List.copyOf(requiredModuleIds);
		}

	}

	/**
	 * A skill's path.
	 * @param stored the stored path, or null when it was never set
	 * @param levels every configured level of the skill, lowest first
	 */
	record Path(SkillDefinition skill, @Nullable CertificationPathEntity stored, List<Level> levels) {

		int pathVersion() {
			return (this.stored == null) ? 0 : this.stored.getPathVersion();
		}

		/** Whether some level requires modules, so that training can award it. */
		boolean awardsAnything() {
			return this.levels.stream().anyMatch(Level::awardable);
		}

	}

	/**
	 * A configured level and what its path entry says.
	 * @param requiredModuleIds the modules the entry adds to the lower levels'
	 * @param cumulativeModuleIds the modules of this level and every lower level (Q5: cumulative)
	 * @param validForMonths how long an award is valid; null for no expiry (Q6)
	 */
	record Level(CertificationLevel level, List<UUID> requiredModuleIds, List<UUID> cumulativeModuleIds,
			@Nullable Integer validForMonths) {

		/** Only a level whose entry requires modules is awarded by training. */
		boolean awardable() {
			return !this.requiredModuleIds.isEmpty();
		}

	}

}
