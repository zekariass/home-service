package com.homeservice.api.training;

import java.time.Instant;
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

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.CertificationPathChangeLifecycle.Event;
import com.homeservice.api.training.CertificationPaths.Level;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;
import com.homeservice.api.training.persistence.CertificationPathChangeEntity;
import com.homeservice.api.training.persistence.CertificationPathChangeRepository;
import com.homeservice.api.training.persistence.CertificationPathEntity;
import com.homeservice.api.training.persistence.CertificationPathRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * The certification paths, for staff in Admin (training.yaml {@code /api/v1/admin/training/certification-paths}
 * and {@code .../certification-path-changes}): what each configured level of each skill requires.
 * Works in the caller's market scope; the caller has checked the staff permissions.
 * <p>
 * <b>Maker-checker</b> (Q1, decided by the owner on 2026-12-31: "path changes need a second
 * approver, because they change pay"). A change is proposed by one staff member ({@link #propose})
 * and applied only when another approves it ({@link #approve}), as the next path version; anyone
 * with the permission may reject it ({@link #reject}). A skill has at most one change awaiting
 * approval. Proposal, approval and rejection are in the StatusHistory and the AuditLog. An approval
 * gives existing awards a grace period for the modules it adds (Q14, {@link CertificationGrace}),
 * and the providers whose completions now meet a level are awarded it after commit
 * ({@link CertificationPathChanged}).
 * <p>
 * A path's {@code lockVersion} is its {@code pathVersion}: 0 before it is first set, and every
 * approved change increments both.
 * <p>
 * <b>Lock order</b>: the path's row, then the change's row, then the required modules' rows in ID
 * order, then the AuditLog, then the timers. A retirement locks its module and then reads the
 * paths, so a module is never both retired and newly required. Award evaluations read the paths
 * with a share lock ({@link CertificationPaths#allForAwarding}), so none is made under the old path
 * after an approval has given the existing awards their grace periods.
 */
@Service
public class CertificationPathService {

	static final String REPLACED_ACTION = "training.certification-path.replaced";

	static final String PROPOSED_ACTION = "training.certification-path-change.proposed";

	static final String REJECTED_ACTION = "training.certification-path-change.rejected";

	private final CertificationPaths paths;

	private final CertificationPathRepository stored;

	private final CertificationPathChangeRepository changes;

	private final TrainingModuleRepository modules;

	private final CertificationAwards awards;

	private final TrainingRecords records;

	private final Timers timers;

	CertificationPathService(CertificationPaths paths, CertificationPathRepository stored,
			CertificationPathChangeRepository changes, TrainingModuleRepository modules, CertificationAwards awards,
			TrainingRecords records, Timers timers) {
		this.paths = paths;
		this.stored = stored;
		this.changes = changes;
		this.modules = modules;
		this.awards = awards;
		this.records = records;
		this.timers = timers;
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
	 * The market's changes awaiting approval, oldest first.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public List<CertificationPathChangeView> pendingChanges() {
		MarketScope.require();
		return this.changes.findByStatusOrderByProposedAtAscIdAsc(CertificationPathChangeStatus.PENDING_APPROVAL)
			.stream()
			.map(this::view)
			.toList();
	}

	/**
	 * Proposes replacing the skill's path (Q1 maker-checker): the change awaits a second staff
	 * member's approval and changes nothing until then.
	 * @param lockVersion the path's {@code lockVersion} as read (its path version)
	 * @throws TrainingSkillNotFoundException for a skill that is not the market's
	 * @throws InvalidTrainingRequestException for a level given twice (400)
	 * @throws TrainingInvalidInputException {@code unknown_certification_level},
	 * {@code module_not_published}, {@code module_languages_not_reviewed}
	 * @throws TrainingStateConflictException when a change of the skill's path already awaits approval
	 * @throws ObjectOptimisticLockingFailureException for a stale {@code lockVersion} (409
	 * {@code concurrent-change})
	 */
	@Transactional
	public CertificationPathChangeView propose(String skillCode, long lockVersion, List<CertificationPathLevelInput> levels,
			@Nullable String note, Actor actor) {
		MarketScope.require();
		SkillDefinition skill = this.paths.skill(skillCode).orElseThrow(() -> new TrainingSkillNotFoundException(skillCode));
		Set<String> given = new HashSet<>();
		for (CertificationPathLevelInput level : levels) {
			if (!given.add(level.levelCode())) {
				throw new InvalidTrainingRequestException("Each level at most once");
			}
		}
		CertificationPathEntity path = this.stored.findForUpdate(skillCode).orElse(null);
		long current = (path == null) ? 0 : path.getPathVersion();
		if (current != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(CertificationPathEntity.class, skillCode);
		}
		if (this.changes.existsBySkillCodeAndStatus(skillCode, CertificationPathChangeStatus.PENDING_APPROVAL)) {
			throw new TrainingStateConflictException("A change of the path already awaits approval");
		}
		validate(skill, levels);
		UUID staffId = TrainingActorView.staffId(actor);
		CertificationPathChangeEntity change;
		try {
			change = this.changes.saveAndFlush(new CertificationPathChangeEntity(skillCode, (int) current,
					CertificationPaths.write(levels), note, staffId, this.records.now()));
		}
		catch (DataIntegrityViolationException ex) {
			// Another change of the skill's first path was proposed at the same time.
			throw new TrainingStateConflictException("A change of the path already awaits approval");
		}
		this.records.recordCreated(CertificationPathChangeLifecycle.RECORD_TYPE, change.id(),
				CertificationPathChangeStatus.PENDING_APPROVAL, CertificationPathChangeLifecycle.PROPOSED_EVENT, actor);
		// The note stays on the change: never free text in the AuditLog.
		this.records.audit(actor, PROPOSED_ACTION, CertificationPathChangeLifecycle.RECORD_TYPE, change.id(),
				Map.of("skillCode", skillCode, "basedOnPathVersion", current, "levels", levels.size()));
		return view(change);
	}

	/**
	 * Approves a change and applies it as the skill's next path version (Q1). Existing awards stay
	 * ACTIVE; those of a level the change adds modules to, whose provider has not completed them,
	 * get the market's grace period (Q14).
	 * @throws CertificationPathChangeNotFoundException for a change that is not the market's
	 * @throws TrainingStateConflictException for a change that is not PENDING_APPROVAL, a skill no
	 * longer configured, or a grace period needed in a market without {@code certificationGraceDays}
	 * @throws AccessNotPermittedException when the approver proposed the change (403)
	 * @throws ObjectOptimisticLockingFailureException when the path changed since the proposal
	 * @throws TrainingInvalidInputException {@code module_not_published},
	 * {@code module_languages_not_reviewed}
	 */
	@Transactional
	public CertificationPathView approve(UUID changeId, Actor actor) {
		MarketScope.require();
		String skillCode = this.changes.findSkillCodeById(changeId)
			.orElseThrow(() -> new CertificationPathChangeNotFoundException(changeId));
		CertificationPathEntity path = this.stored.findForUpdate(skillCode).orElse(null);
		CertificationPathChangeEntity change = this.changes.findForUpdate(changeId)
			.orElseThrow(() -> new CertificationPathChangeNotFoundException(changeId));
		boolean approverIsNotMaker = actor.type() != ActorType.STAFF
				|| !actor.id().equals(change.getProposedByStaffId().toString());
		if (!approverIsNotMaker) {
			throw new AccessNotPermittedException();
		}
		// Before anything is read for the change: only a PENDING_APPROVAL change, only by staff (409
		// otherwise).
		TransitionResult<CertificationPathChangeStatus, Event> result = TrainingRecords.apply(
				CertificationPathChangeLifecycle.TABLE, change.getStatus(), Event.APPROVE, actor,
				new CertificationPathChangeLifecycle.Context(approverIsNotMaker));
		UUID staffId = TrainingActorView.staffId(actor);
		SkillDefinition skill = this.paths.skill(skillCode)
			.orElseThrow(() -> new TrainingStateConflictException("The skill is no longer configured"));
		int current = (path == null) ? 0 : path.getPathVersion();
		if (current != change.getBasedOnPathVersion()) {
			throw new ObjectOptimisticLockingFailureException(CertificationPathEntity.class, skillCode);
		}
		List<CertificationPathLevelInput> proposed = CertificationPaths.read(change.getLevels())
			.stream()
			.map(level -> new CertificationPathLevelInput(level.levelCode(), level.requiredModuleIds(),
					level.validForMonths()))
			.toList();
		validate(skill, proposed);
		Instant now = this.records.now();
		int next = current + 1;
		// Reads only: refuses (409) before anything is written when a grace period is needed and the
		// market has none configured.
		List<TimerRequest> gracePeriods = this.awards.gracePeriods(skillCode,
				CertificationPaths.levels(skill, (path == null) ? "[]" : path.getLevels()),
				CertificationPaths.levels(skill, change.getLevels()), next,
				this.records.certificationGraceDays(), now);
		if (path == null) {
			try {
				path = this.stored.saveAndFlush(new CertificationPathEntity(skillCode, change.getLevels(),
						change.getNote(), change.getProposedByStaffId()));
			}
			catch (DataIntegrityViolationException ex) {
				throw new ObjectOptimisticLockingFailureException(CertificationPathEntity.class, skillCode, ex);
			}
		}
		else {
			path.replace(change.getLevels(), change.getNote(), change.getProposedByStaffId());
		}
		change.changeStatus(result.to());
		change.approved(staffId, now, path.getPathVersion());
		this.stored.flush();
		this.changes.flush();
		this.records.recordTransition(CertificationPathChangeLifecycle.RECORD_TYPE, change.id(), result, actor);
		this.records.audit(actor, REPLACED_ACTION, "training.certification-path", path.id(),
				Map.of("skillCode", skillCode, "pathVersion", path.getPathVersion(), "levels", proposed.size(),
						"changeId", change.id().toString(), "proposedByStaffId",
						change.getProposedByStaffId().toString(), "gracePeriods", gracePeriods.size()));
		gracePeriods.forEach(this.timers::schedule);
		this.records.publish(new CertificationPathChanged(UuidV7.next(), MarketScope.require(), skillCode,
				path.getPathVersion()));
		Path replaced = this.paths.path(skill, path);
		return view(replaced, this.paths.moduleRefs(replaced.levels()
			.stream()
			.flatMap(level -> level.requiredModuleIds().stream())
			.toList()));
	}

	/**
	 * Rejects a change, which withdraws it when its proposer does (Q1: maker-checker guards the
	 * approval, not the refusal). The reason stays on the change, never in the AuditLog.
	 * @throws CertificationPathChangeNotFoundException for a change that is not the market's
	 * @throws TrainingStateConflictException for a change that is not PENDING_APPROVAL
	 */
	@Transactional
	public CertificationPathChangeView reject(UUID changeId, String reason, Actor actor) {
		MarketScope.require();
		CertificationPathChangeEntity change = this.changes.findForUpdate(changeId)
			.orElseThrow(() -> new CertificationPathChangeNotFoundException(changeId));
		TransitionResult<CertificationPathChangeStatus, Event> result = TrainingRecords.apply(
				CertificationPathChangeLifecycle.TABLE, change.getStatus(), Event.REJECT, actor,
				new CertificationPathChangeLifecycle.Context(true));
		change.changeStatus(result.to());
		change.rejected(TrainingActorView.staffId(actor), this.records.now(), reason);
		this.changes.flush();
		this.records.recordTransition(CertificationPathChangeLifecycle.RECORD_TYPE, change.id(), result, actor);
		this.records.audit(actor, REJECTED_ACTION, CertificationPathChangeLifecycle.RECORD_TYPE, change.id(),
				Map.of("skillCode", change.getSkillCode()));
		return view(change);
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
		Set<UUID> counting = this.paths.counting(ids);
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
				else if (!counting.contains(required.get(j))) {
					// Q12, decided: every market language, each reviewed by a native speaker.
					errors.add(new InputError("/levels/" + i + "/requiredModuleIds/" + j,
							"module_languages_not_reviewed"));
				}
			}
		}
		TrainingInvalidInputException.throwIfAny("The certification path is not acceptable.", errors);
	}

	private CertificationPathChangeView view(CertificationPathChangeEntity change) {
		List<Level> levels = this.paths.skill(change.getSkillCode())
			.map(skill -> CertificationPaths.levels(skill, change.getLevels()))
			.orElse(List.of());
		Map<UUID, TrainingModuleRefView> refs = this.paths.moduleRefs(levels.stream()
			.flatMap(level -> level.requiredModuleIds().stream())
			.toList());
		UUID decidedBy = change.getDecidedByStaffId();
		return new CertificationPathChangeView(change.id(), change.getSkillCode(), change.getStatus(),
				change.getBasedOnPathVersion(), levels.stream().map(level -> level(level, refs)).toList(),
				change.getNote(), TrainingActorView.staff(change.getProposedByStaffId()), change.getProposedAt(),
				(decidedBy == null) ? null : TrainingActorView.staff(decidedBy), change.getDecidedAt(),
				change.getRejectionReason(), change.getAppliedPathVersion());
	}

	private static CertificationPathView.Level level(Level level, Map<UUID, TrainingModuleRefView> refs) {
		return new CertificationPathView.Level(CertificationPaths.level(level.level()),
				level.requiredModuleIds().stream().map(refs::get).filter(Objects::nonNull).toList(),
				level.validForMonths());
	}

	private static CertificationPathView view(Path path, Map<UUID, TrainingModuleRefView> refs) {
		CertificationPathEntity stored = path.stored();
		List<CertificationPathView.Level> levels = new ArrayList<>();
		for (Level level : path.levels()) {
			levels.add(level(level, refs));
		}
		// OPEN-QUESTION (P1.T0-C, Q5; https://github.com/zekariass/home-service/pull/94): what each level
		// requires is not defined. A path never set is shown as illustrative, with no requirements.
		return new CertificationPathView(path.skill().code(), path.skill().categoryCode(),
				CertificationPaths.names(path.skill().names()), path.pathVersion(), path.pathVersion(), levels,
				(stored == null) || stored.isIllustrative(), (stored == null) ? null : stored.updatedAt(),
				(stored == null) ? null : TrainingActorView.staff(stored.getUpdatedByStaffId()));
	}

}
