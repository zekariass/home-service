package com.homeservice.api.training;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.CertificationPaths.Level;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;
import com.homeservice.api.training.persistence.CertificationPathEntity;
import com.homeservice.api.training.persistence.CertificationPathRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * The certification paths, for staff in Admin (training.yaml {@code /api/v1/admin/training/certification-paths}):
 * what each configured level of each skill requires. Works in the caller's market scope; the caller
 * has checked the staff permissions. Every replacement is a new path version, in the AuditLog, and
 * the providers whose completions now meet a level are awarded it after commit
 * ({@link CertificationPathChanged}).
 * <p>
 * A path's {@code lockVersion} is its {@code pathVersion}: 0 before it is first set, and every
 * replacement increments both.
 */
@Service
public class CertificationPathService {

	static final String REPLACED_ACTION = "training.certification-path.replaced";

	private final CertificationPaths paths;

	private final CertificationPathRepository stored;

	private final TrainingModuleRepository modules;

	private final TrainingRecords records;

	CertificationPathService(CertificationPaths paths, CertificationPathRepository stored,
			TrainingModuleRepository modules, TrainingRecords records) {
		this.paths = paths;
		this.stored = stored;
		this.modules = modules;
		this.records = records;
	}

	/**
	 * One path per skill of the market, in the skills' configured order.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public List<CertificationPathView> list() {
		MarketScope.require();
		List<Path> all = this.paths.all();
		Map<UUID, TrainingModuleRefView> refs = this.paths.moduleRefs(all.stream()
			.flatMap(path -> path.levels().stream())
			.flatMap(level -> level.requiredModuleIds().stream())
			.toList());
		return all.stream().map(path -> view(path, refs)).toList();
	}

	/**
	 * Replaces the skill's path as its next version.
	 * <p>
	 * OPEN-QUESTION (P1.T0-C, Q14; https://github.com/zekariass/home-service/pull/94): what happens to
	 * existing awards when a path changes is not settled. ILLUSTRATIVE placeholder: they stay ACTIVE;
	 * the new path applies only to awards made from then on. OPEN-QUESTION (Q1, same link): whether a
	 * path change needs maker-checker approval. Placeholder: no, its own permission, audited.
	 * @param lockVersion the path's {@code lockVersion} as read (its path version)
	 * @throws TrainingSkillNotFoundException for a skill that is not the market's
	 * @throws InvalidTrainingRequestException for a level given twice (400)
	 * @throws TrainingInvalidInputException {@code unknown_certification_level},
	 * {@code module_not_published}
	 * @throws ObjectOptimisticLockingFailureException for a stale {@code lockVersion}, or another
	 * replacement of the path at the same time (409 {@code concurrent-change})
	 */
	@Transactional
	public CertificationPathView replace(String skillCode, long lockVersion, List<CertificationPathLevelInput> levels,
			@Nullable String note, Actor actor) {
		MarketScope.require();
		SkillDefinition skill = this.paths.skill(skillCode).orElseThrow(() -> new TrainingSkillNotFoundException(skillCode));
		Set<String> given = new HashSet<>();
		for (CertificationPathLevelInput level : levels) {
			if (!given.add(level.levelCode())) {
				throw new InvalidTrainingRequestException("Each level at most once");
			}
		}
		// Lock order: the path, then its modules in ID order. A retirement locks its module and then
		// reads the paths, so a module is never both retired and newly required.
		CertificationPathEntity path = this.stored.findForUpdate(skillCode).orElse(null);
		long current = (path == null) ? 0 : path.getPathVersion();
		if (current != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(CertificationPathEntity.class, skillCode);
		}
		validate(skill, levels);
		UUID staffId = TrainingActorView.staffId(actor);
		String json = CertificationPaths.write(levels);
		if (path == null) {
			try {
				path = this.stored.saveAndFlush(new CertificationPathEntity(skillCode, json, note, staffId));
			}
			catch (DataIntegrityViolationException ex) {
				// Another request set the skill's first path at the same time.
				throw new ObjectOptimisticLockingFailureException(CertificationPathEntity.class, skillCode, ex);
			}
		}
		else {
			path.replace(json, note, staffId);
			this.stored.flush();
		}
		// The note stays on the record: never free text in the AuditLog.
		this.records.audit(actor, REPLACED_ACTION, "training.certification-path", path.id(),
				Map.of("skillCode", skillCode, "pathVersion", path.getPathVersion(), "levels", levels.size()));
		this.records.publish(new CertificationPathChanged(UuidV7.next(), MarketScope.require(), skillCode,
				path.getPathVersion()));
		Path replaced = this.paths.path(skill, path);
		return view(replaced, this.paths.moduleRefs(replaced.levels()
			.stream()
			.flatMap(level -> level.requiredModuleIds().stream())
			.toList()));
	}

	private void validate(SkillDefinition skill, List<CertificationPathLevelInput> levels) {
		List<UUID> ids = levels.stream()
			.flatMap(level -> level.requiredModuleIds().stream())
			.distinct()
			.sorted()
			.toList();
		Map<UUID, TrainingModuleEntity> found = new HashMap<>();
		for (UUID id : ids) {
			this.modules.findForUpdate(id).ifPresent(module -> found.put(id, module));
		}
		List<InputError> errors = new ArrayList<>();
		for (int i = 0; i < levels.size(); i++) {
			CertificationPathLevelInput level = levels.get(i);
			if (CertificationPaths.rank(skill, level.levelCode()) < 0) {
				errors.add(new InputError("/levels/" + i + "/levelCode", "unknown_certification_level"));
			}
			List<UUID> required = level.requiredModuleIds();
			for (int j = 0; j < required.size(); j++) {
				TrainingModuleEntity module = found.get(required.get(j));
				if (module == null || module.getStatus() != TrainingModuleStatus.PUBLISHED) {
					errors.add(new InputError("/levels/" + i + "/requiredModuleIds/" + j, "module_not_published"));
				}
			}
		}
		TrainingInvalidInputException.throwIfAny("The certification path is not acceptable.", errors);
	}

	private static CertificationPathView view(Path path, Map<UUID, TrainingModuleRefView> refs) {
		CertificationPathEntity stored = path.stored();
		List<CertificationPathView.Level> levels = new ArrayList<>();
		for (Level level : path.levels()) {
			levels.add(new CertificationPathView.Level(CertificationPaths.level(level.level()),
					level.requiredModuleIds().stream().map(refs::get).filter(Objects::nonNull).toList(),
					level.validForMonths()));
		}
		// OPEN-QUESTION (P1.T0-C, Q5; https://github.com/zekariass/home-service/pull/94): what each level
		// requires is not defined. A path never set is shown as illustrative, with no requirements.
		return new CertificationPathView(path.skill().code(), path.skill().categoryCode(),
				CertificationPaths.names(path.skill().names()), path.pathVersion(), path.pathVersion(), levels,
				(stored == null) || stored.isIllustrative(), (stored == null) ? null : stored.updatedAt(),
				(stored == null) ? null : TrainingActorView.staff(stored.getUpdatedByStaffId()));
	}

}
