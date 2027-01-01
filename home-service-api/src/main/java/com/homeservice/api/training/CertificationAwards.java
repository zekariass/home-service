package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.ProviderCertifications;
import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.CertificationAwardLifecycle.Event;
import com.homeservice.api.training.CertificationPaths.Level;
import com.homeservice.api.training.CertificationPaths.Path;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.CertificationPathRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;

/**
 * Makes and ends certification awards (training.yaml "COMPLETIONS, CERTIFICATION PATHS AND
 * AWARDS"), in the caller's transaction and market scope. <b>The caller holds the provider's lock</b>
 * ({@code ProviderTrainingLocks}), so two evaluations of one provider never both award a level.
 * <p>
 * An award is made for each level of a path, lowest first, whose modules and those of every lower
 * level with a path entry are all COMPLETED (Q5, ILLUSTRATIVE placeholder: cumulative, nothing
 * else required). Evaluation stops at the first level that is not met, and it stops too at a level
 * with an ended (REVOKED or EXPIRED) award unless one of the completions it would rest on is newer
 * than that award's end: a level that was taken away is not given back on evidence it already had,
 * whatever the path now requires, and neither is any level above it (fail closed). The provider's
 * level for the skill is then raised to the highest level of their ACTIVE awards through the
 * provider module, never lowered by an award (Q7). Ending an award lowers it to the highest
 * remaining ACTIVE level, or none, and never raises it.
 * <p>
 * <b>Lock order</b>: the provider's training lock (the caller's), the award rows, the provider
 * record's row, the market's AuditLog chain, the timer rows. The provider module locks the record
 * before it appends to the AuditLog, so this module takes the record (through
 * {@link ProviderCertifications}) before any AuditLog entry of its own: the other order deadlocks
 * against a provider change.
 */
@Component
class CertificationAwards {

	static final String AWARDED_ACTION = "training.certification-award.awarded";

	static final String REVOKED_ACTION = "training.certification-award.revoked";

	static final String EXPIRED_ACTION = "training.certification-award.expired";

	private final CertificationPaths paths;

	private final CertificationPathRepository storedPaths;

	private final CertificationAwardRepository awards;

	private final TrainingCompletionRepository completions;

	private final ProviderCertifications certifications;

	private final TrainingRecords records;

	private final Timers timers;

	CertificationAwards(CertificationPaths paths, CertificationPathRepository storedPaths,
			CertificationAwardRepository awards, TrainingCompletionRepository completions,
			ProviderCertifications certifications, TrainingRecords records, Timers timers) {
		this.paths = paths;
		this.storedPaths = storedPaths;
		this.awards = awards;
		this.completions = completions;
		this.certifications = certifications;
		this.records = records;
		this.timers = timers;
	}

	/** Evaluates every path of the market for the provider, after a new completion. */
	@Transactional(propagation = Propagation.MANDATORY)
	List<CertificationAwardEntity> evaluate(UUID providerId) {
		List<CertificationAwardEntity> made = new ArrayList<>();
		for (Path path : this.paths.all()) {
			made.addAll(evaluate(providerId, path));
		}
		return made;
	}

	/** Evaluates one skill's path for the provider, after the path changed. */
	@Transactional(propagation = Propagation.MANDATORY)
	List<CertificationAwardEntity> evaluate(UUID providerId, String skillCode) {
		return this.paths.skill(skillCode)
			.map(skill -> evaluate(providerId, this.paths.path(skill, this.storedPaths.findBySkillCode(skillCode).orElse(null))))
			.orElse(List.of());
	}

	private List<CertificationAwardEntity> evaluate(UUID providerId, Path path) {
		if (!path.awardsAnything()) {
			return List.of();
		}
		Map<UUID, TrainingCompletionEntity> completedModules = this.completions
			.findByProviderIdAndStatus(providerId, TrainingCompletionStatus.COMPLETED)
			.stream()
			.collect(Collectors.toMap(TrainingCompletionEntity::getModuleId, completion -> completion));
		String skillCode = path.skill().code();
		List<CertificationAwardEntity> existing = this.awards
			.findByProviderIdAndSkillCodeOrderByAwardedAtDescIdDesc(providerId, skillCode);
		List<CertificationAwardEntity> made = new ArrayList<>();
		for (Level level : path.levels()) {
			if (!level.awardable()) {
				continue;
			}
			if (!completedModules.keySet().containsAll(level.cumulativeModuleIds())) {
				break;
			}
			String levelCode = level.level().code();
			if (existing.stream().anyMatch(award -> award.getLevelCode().equals(levelCode)
					&& award.getStatus() == CertificationAwardStatus.ACTIVE)) {
				continue;
			}
			List<TrainingCompletionEntity> evidence = level.cumulativeModuleIds()
				.stream()
				.map(completedModules::get)
				.toList();
			if (!newerThanEveryEnd(existing, levelCode, evidence)) {
				break;
			}
			made.add(insert(providerId, path, level,
					evidence.stream().map(TrainingCompletionEntity::id).collect(Collectors.toSet())));
		}
		if (made.isEmpty()) {
			return made;
		}
		// The provider record's row before any AuditLog entry (lock order above).
		applyHighest(providerId, path.skill(), made);
		made.forEach(this::recordAwarded);
		return made;
	}

	/**
	 * Whether a level may be awarded on this evidence: it has no ended award, or the evidence is
	 * newer than the latest end of its ended awards. When that latest end is an expiry, every
	 * completion the level rests on (its cumulative modules) must be newer; after a revocation, one
	 * newer completion is enough.
	 * <p>
	 * OPEN-QUESTION (Q6; https://github.com/zekariass/home-service/pull/94): what a refresher must
	 * cover to give back an expired level is not settled: (a) any one of its modules, (b) every
	 * module the level rests on, or (c) a dedicated refresher module. Fail-closed placeholder (b),
	 * so one refresher never gives back the levels above it, nor a level of several modules.
	 * <p>
	 * OPEN-QUESTION (P1.T0-C, Q1 and Q14; https://github.com/zekariass/home-service/pull/94): how a
	 * revocation is lifted, and what a path change does to a level that was taken away, are not
	 * settled. Fail-closed placeholder: only evidence that is newer than the end earns the level
	 * again (a retake, once T1b-2 can withdraw a completion); dropping a module from the path or
	 * adding one the provider had already completed does not.
	 */
	private static boolean newerThanEveryEnd(List<CertificationAwardEntity> existing, String levelCode,
			List<TrainingCompletionEntity> evidence) {
		Optional<CertificationAwardEntity> lastEnded = existing.stream()
			.filter(award -> award.getLevelCode().equals(levelCode))
			.filter(award -> award.getStatus() != CertificationAwardStatus.ACTIVE)
			.max(Comparator.comparing(award -> Objects.requireNonNull(award.getEndedAt(), "endedAt")));
		if (lastEnded.isEmpty()) {
			return true;
		}
		Instant lastEnd = Objects.requireNonNull(lastEnded.get().getEndedAt(), "endedAt");
		if (lastEnded.get().getStatus() == CertificationAwardStatus.EXPIRED) {
			return evidence.stream().allMatch(completion -> completion.getCompletedAt().isAfter(lastEnd));
		}
		return evidence.stream().anyMatch(completion -> completion.getCompletedAt().isAfter(lastEnd));
	}

	/** Stores the award; its history, AuditLog entry, timer and event follow the provider's row. */
	private CertificationAwardEntity insert(UUID providerId, Path path, Level level, Set<UUID> evidence) {
		Instant now = this.records.now();
		ZoneId zone = this.records.timeZone();
		// Q6, decided: which skills need a refresher is configuration, the path level's validForMonths
		// (12 for an annual refresher; absent, no expiry). The award is valid to the day before the same
		// day of the month that many months on; an expired level is earned again by refreshers
		// (TrainingCompletionRecorder.refresherDue).
		LocalDate expiresOn = (level.validForMonths() == null) ? null
				: LocalDate.ofInstant(now, zone).plusMonths(level.validForMonths()).minusDays(1);
		return this.awards.saveAndFlush(new CertificationAwardEntity(providerId, path.skill().code(),
				level.level().code(), now, path.pathVersion(), CertificationPaths.writeIds(evidence), expiresOn));
	}

	private void recordAwarded(CertificationAwardEntity award) {
		UUID providerId = award.getProviderId();
		LocalDate expiresOn = award.getExpiresOn();
		ZoneId zone = this.records.timeZone();
		Actor system = TrainingRecords.system();
		this.records.recordCreated(CertificationAwardLifecycle.RECORD_TYPE, award.id(), CertificationAwardStatus.ACTIVE,
				CertificationAwardLifecycle.AWARDED_EVENT, system);
		this.records.audit(system, AWARDED_ACTION, CertificationAwardLifecycle.RECORD_TYPE, award.id(),
				Map.of("providerId", providerId.toString(), "skillCode", award.getSkillCode(), "levelCode",
						award.getLevelCode(), "pathVersion", award.getPathVersion()));
		if (expiresOn != null) {
			this.timers.schedule(CertificationExpiry.timer(award, zone));
		}
		this.records.publish(new CertificationAwarded(UuidV7.next(), MarketScope.require(), providerId,
				award.getSkillCode(), award.getLevelCode(), award.id()));
	}

	/**
	 * Raises the provider's level to the highest level of the skill's ACTIVE awards, and records on
	 * that award whether the record changed. The other awards just made did not change it.
	 */
	private void applyHighest(UUID providerId, SkillDefinition skill, List<CertificationAwardEntity> made) {
		Optional<CertificationAwardEntity> highest = highestActive(providerId, skill);
		if (highest.isEmpty()) {
			return;
		}
		boolean changed = this.certifications.raiseTrainingLevel(providerId, skill.code(),
				highest.get().getLevelCode(), highest.get().id());
		for (CertificationAwardEntity award : made) {
			award.applied(changed && award.id().equals(highest.get().id()));
		}
		this.awards.flush();
	}

	/**
	 * Revokes an ACTIVE award: the reason stays on the award, never in the AuditLog. The caller
	 * holds the provider's lock and the award's row.
	 * @throws TrainingStateConflictException for an award that is not ACTIVE
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	CertificationAwardEntity revoke(CertificationAwardEntity award, Actor staff, String reason) {
		return change(award, Event.REVOKE, staff, new CertificationAwardLifecycle.Context(false),
				new Revocation(TrainingActorView.staffId(staff), reason));
	}

	/**
	 * Expires an ACTIVE award whose expiry is reached by the server's clock. The caller holds the
	 * provider's lock and the award's row.
	 * @throws TrainingStateConflictException for an award that is not ACTIVE or not due
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	CertificationAwardEntity expire(CertificationAwardEntity award) {
		LocalDate expiresOn = award.getExpiresOn();
		boolean reached = expiresOn != null
				&& !this.records.now().isBefore(CertificationExpiry.dueAt(expiresOn, this.records.timeZone()));
		return change(award, Event.EXPIRE, TrainingRecords.system(), new CertificationAwardLifecycle.Context(reached),
				null);
	}

	/**
	 * Every status change of an award: the table decides (a rejection is answered as 409, before
	 * anything is written), the end's facts and the new status are stored, the history and the
	 * AuditLog record it, and the row's side effects run.
	 * @param revocation who revoked the award and why, for a revocation
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	CertificationAwardEntity change(CertificationAwardEntity award, Event event, Actor actor,
			CertificationAwardLifecycle.Context context, @Nullable Revocation revocation) {
		TransitionResult<CertificationAwardStatus, Event> result = TrainingRecords
			.apply(CertificationAwardLifecycle.TABLE, award.getStatus(), event, actor, context);
		Instant now = this.records.now();
		if (result.to() == CertificationAwardStatus.REVOKED) {
			Revocation facts = Objects.requireNonNull(revocation, "revocation");
			award.revoked(now, facts.staffId(), facts.reason());
		}
		else {
			award.expired(now);
		}
		end(award, result, actor, (result.to() == CertificationAwardStatus.REVOKED) ? REVOKED_ACTION : EXPIRED_ACTION);
		return award;
	}

	private void end(CertificationAwardEntity award, TransitionResult<CertificationAwardStatus, Event> result,
			Actor actor, String action) {
		award.changeStatus(result.to());
		this.awards.flush();
		// The provider record's row before any AuditLog entry (lock order above).
		if (result.sideEffects().contains(CertificationAwardLifecycle.SET_PROVIDER_LEVEL)) {
			lowerToActive(award);
		}
		this.records.recordTransition(CertificationAwardLifecycle.RECORD_TYPE, award.id(), result, actor);
		this.records.audit(actor, action, CertificationAwardLifecycle.RECORD_TYPE, award.id(),
				Map.of("providerId", award.getProviderId().toString(), "skillCode", award.getSkillCode(), "levelCode",
						award.getLevelCode()));
		if (result.sideEffects().contains(CertificationAwardLifecycle.CANCEL_EXPIRY_TIMER)) {
			CertificationExpiry.cancel(this.timers, award.id());
		}
		this.records.publish(new CertificationAwardEnded(UuidV7.next(), MarketScope.require(), award.getProviderId(),
				award.getSkillCode(), award.getLevelCode(), award.id()));
	}

	/**
	 * Lowers the provider's level to the highest level of the skill's remaining ACTIVE awards, or to
	 * none, when it is above it; never raises it (Q7 conservative placeholder: a level staff lowered
	 * stays lowered). Fails closed: a skill no longer configured, or awards of levels no longer
	 * configured, leave no level.
	 */
	private void lowerToActive(CertificationAwardEntity ended) {
		UUID providerId = ended.getProviderId();
		Optional<SkillDefinition> skill = this.paths.skill(ended.getSkillCode());
		@Nullable String level = skill.flatMap(definition -> highestActive(providerId, definition))
			.map(CertificationAwardEntity::getLevelCode)
			.orElse(null);
		this.certifications.lowerTrainingLevel(providerId, ended.getSkillCode(), level, ended.id());
	}

	private Optional<CertificationAwardEntity> highestActive(UUID providerId, SkillDefinition skill) {
		return this.awards.findByProviderIdAndSkillCodeOrderByAwardedAtDescIdDesc(providerId, skill.code())
			.stream()
			.filter(award -> award.getStatus() == CertificationAwardStatus.ACTIVE)
			.filter(award -> CertificationPaths.rank(skill, award.getLevelCode()) >= 0)
			.max(Comparator.comparingInt(award -> CertificationPaths.rank(skill, award.getLevelCode())));
	}

	/** The staff user who revokes an award, and their reason (kept on the award only). */
	record Revocation(UUID staffId, String reason) {

		@Override
		public String toString() {
			return "Revocation[staffId=" + this.staffId + "]";
		}

	}

	/** The award's completion IDs. */
	static List<UUID> completionIds(CertificationAwardEntity award) {
		return CertificationPaths.readIds(award.getCompletionIds());
	}

}
