package com.homeservice.api.training;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.training.CertificationPaths.Level;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.TrainingProviders.OpenRecord;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;

/**
 * The signed-in provider's career ladder, for the provider app (training.yaml
 * {@code listMyCertifications}). Works in the caller's market scope.
 */
@Service
public class MyCertificationService {

	private final TrainingProviders providers;

	private final ProviderDirectory directory;

	private final CertificationPaths paths;

	private final CertificationAwardRepository awards;

	private final TrainingCompletionRepository completions;

	MyCertificationService(TrainingProviders providers, ProviderDirectory directory, CertificationPaths paths,
			CertificationAwardRepository awards, TrainingCompletionRepository completions) {
		this.providers = providers;
		this.directory = directory;
		this.paths = paths;
		this.awards = awards;
		this.completions = completions;
	}

	/**
	 * Each skill the provider holds, and each skill with a path that can award a level in a
	 * category the provider applied for or is activated for (or of a skill they hold), in the
	 * skills' configured order.
	 * @throws TrainingProviderNotFoundException without an open provider record
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public List<MyCertificationView> list(UUID accountId) {
		MarketScope.require();
		OpenRecord record = this.providers.openRecordOf(accountId);
		ProviderCandidateView provider = this.directory.find(record.providerId())
			.orElseThrow(TrainingProviderNotFoundException::new);
		Map<String, ProviderCandidateView.Skill> held = provider.skills()
			.stream()
			.collect(Collectors.toMap(ProviderCandidateView.Skill::skillCode, skill -> skill, (a, b) -> a));
		Set<String> categories = Set.copyOf(this.providers.categoriesOf(accountId));
		Set<UUID> completed = this.completions
			.findByProviderIdAndStatus(provider.id(), TrainingCompletionStatus.COMPLETED)
			.stream()
			.map(TrainingCompletionEntity::getModuleId)
			.collect(Collectors.toSet());
		Map<String, List<CertificationAwardEntity>> awardsBySkill = this.awards
			.findByProviderIdOrderByAwardedAtDescIdDesc(provider.id())
			.stream()
			.collect(Collectors.groupingBy(CertificationAwardEntity::getSkillCode));
		List<Path> shown = this.paths.all()
			.stream()
			.filter(path -> held.containsKey(path.skill().code())
					|| (path.awardsAnything() && categories.contains(path.skill().categoryCode())))
			.toList();
		Map<UUID, TrainingModuleRefView> refs = this.paths.moduleRefs(shown.stream()
			.flatMap(path -> path.levels().stream())
			.flatMap(level -> level.cumulativeModuleIds().stream())
			.toList());
		List<MyCertificationView> items = new ArrayList<>();
		for (Path path : shown) {
			SkillDefinition skill = path.skill();
			ProviderCandidateView.Skill holding = held.get(skill.code());
			@Nullable String currentCode = (holding == null) ? null : holding.certificationLevel();
			items.add(new MyCertificationView(skill.code(), skill.categoryCode(), CertificationPaths.names(skill.names()),
					(currentCode == null) ? null : CertificationPaths.level(skill, currentCode),
					awardsBySkill.getOrDefault(skill.code(), List.of())
						.stream()
						.map(award -> new MyCertificationView.Award(award.id(),
								CertificationPaths.level(skill, award.getLevelCode()), award.getStatus(),
								award.getAwardedAt(), award.getExpiresOn()))
						.toList(),
					nextLevel(path, CertificationPaths.rank(skill, currentCode), completed, refs).orElse(null)));
		}
		return items;
	}

	/** The first level above the current one that training can award, with every module it needs. */
	private static Optional<MyCertificationView.NextLevel> nextLevel(Path path, int currentRank, Set<UUID> completed,
			Map<UUID, TrainingModuleRefView> refs) {
		List<Level> levels = path.levels();
		for (int rank = currentRank + 1; rank < levels.size(); rank++) {
			Level level = levels.get(rank);
			if (!level.awardable()) {
				continue;
			}
			return Optional.of(new MyCertificationView.NextLevel(CertificationPaths.level(level.level()),
					level.cumulativeModuleIds()
						.stream()
						.map(refs::get)
						.filter(ref -> ref != null)
						.map(ref -> new MyCertificationView.RequiredModule(ref.moduleId(), ref.code(), ref.names(),
								completed.contains(ref.moduleId())))
						.toList()));
		}
		return Optional.empty();
	}

}
