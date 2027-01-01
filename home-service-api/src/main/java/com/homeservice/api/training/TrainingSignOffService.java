package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * Practical sign-offs and voidings by staff (training.yaml "PRACTICAL SIGN-OFF", "COMPLETIONS",
 * {@code recordAdminPracticalSignOff}, {@code voidAdminPracticalSignOff},
 * {@code voidAdminProviderQuizAttempt}). Each runs under the provider's training lock, in the
 * module's lock order: training's lock, then the award rows and the provider record's row (when a
 * completion makes an award), then the AuditLog, then the timers. One exception, as on a quiz
 * submission: voiding an ISSUED attempt cancels its expiry timer before the AuditLog entry. That
 * cannot deadlock, because the expiry handler, which holds the timer's row, only tries the
 * training lock and gives way ({@code QuizAttemptExpiry}).
 * <p>
 * Q1 (decided 2026-12-31): trainers and training leads sign off, through the permission
 * {@code training.record-sign-offs}, whichever roles hold it; the signed-in staff user is the
 * trainer, never someone else on their behalf.
 * OPEN-QUESTION (P1.T0-C, Q1; https://github.com/zekariass/home-service/pull/94): "a trainer can
 * never sign off themselves" cannot be checked yet: staff and provider identities are separate
 * (Design §15.10) and identity links no staff user to a provider account. Until it does, the
 * trainer is recorded on every sign-off and in the AuditLog.
 */
@Service
public class TrainingSignOffService {

	static final String RECORD_OPERATION = "recordAdminPracticalSignOff";

	static final String SIGN_OFF_RECORDED_ACTION = "training.practical-sign-off.recorded";

	static final String SIGN_OFF_VOIDED_ACTION = "training.practical-sign-off.voided";

	static final String ATTEMPT_VOIDED_ACTION = "training.quiz-attempt.voided";

	private final PracticalSignOffRepository signOffs;

	private final QuizAttemptRepository attempts;

	private final TrainingCompletionRepository completions;

	private final TrainingModuleRepository modules;

	private final ProviderDirectory directory;

	private final ProviderTrainingLocks locks;

	private final TrainingIdempotency idempotency;

	private final TrainingTransitions transitions;

	private final TrainingCompletionRecorder recorder;

	private final TrainingRecords records;

	TrainingSignOffService(PracticalSignOffRepository signOffs, QuizAttemptRepository attempts,
			TrainingCompletionRepository completions, TrainingModuleRepository modules, ProviderDirectory directory,
			ProviderTrainingLocks locks, TrainingIdempotency idempotency, TrainingTransitions transitions,
			TrainingCompletionRecorder recorder, TrainingRecords records) {
		this.signOffs = signOffs;
		this.attempts = attempts;
		this.completions = completions;
		this.modules = modules;
		this.directory = directory;
		this.locks = locks;
		this.idempotency = idempotency;
		this.transitions = transitions;
		this.recorder = recorder;
		this.records = records;
	}

	/**
	 * Records a practical assessment of the provider for a module, with {@code trainer} as its
	 * trainer. A COMPETENT sign-off may complete the module, and the completion may make a
	 * certification award, in the same transaction. A retry with the same Idempotency-Key gets the
	 * first request's answer again: the sign-off as it is now, or the refusal it got.
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws TrainingModuleNotFoundException for a module that is not the market's
	 * @throws TrainingStateConflictException for a closed record, or a module that is not PUBLISHED
	 * or needs no practical sign-off
	 * @throws TrainingInvalidInputException {@code in_future} for an assessment day after today in
	 * the market's time zone
	 * @throws TrainingRefusalReplayException for a retry of a refused request
	 * @throws TrainingIdempotencyKeyReusedException for the key of another request
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	// A final refusal commits its key: every refusal is thrown before anything else is written.
	// noRollbackFor would also commit a half-done sign-off if one of these exceptions came later, so
	// nothing after checkRecordable may throw them: the market's settings (TrainingRecords.timeZone)
	// are read there first, and the completion and award steps create records without a transition
	// table, which is what throws TrainingStateConflictException.
	@Transactional(noRollbackFor = { ProviderNotFoundException.class, TrainingModuleNotFoundException.class,
			TrainingStateConflictException.class, TrainingInvalidInputException.class })
	public PracticalSignOffView record(UUID providerId, UUID moduleId, SignOffOutcome outcome, LocalDate assessedOn,
			@Nullable String note, Actor trainer, String idempotencyKey) {
		MarketScope.require();
		UUID trainerId = TrainingActorView.staffId(trainer);
		this.locks.lock(providerId);
		Instant now = this.records.now();
		TrainingIdempotency.Request request = new TrainingIdempotency.Request(RECORD_OPERATION, "STAFF:" + trainerId,
				idempotencyKey, String.join("\n", RECORD_OPERATION, providerId.toString(), moduleId.toString(),
						outcome.name(), assessedOn.toString(), Objects.toString(note, "")));
		Optional<TrainingIdempotency.Answer> first = this.idempotency.find(request, now);
		if (first.isPresent()) {
			TrainingRefusalReplayException refusal = first.get().refusal();
			if (refusal != null) {
				throw refusal;
			}
			UUID recordedId = Objects.requireNonNull(first.get().resultId());
			return view(this.signOffs.findById(recordedId)
				.orElseThrow(() -> new IllegalStateException("Stored idempotency result is missing")));
		}
		TrainingModuleEntity module;
		try {
			module = checkRecordable(providerId, moduleId, assessedOn, now);
		}
		catch (ProviderNotFoundException | TrainingModuleNotFoundException | TrainingStateConflictException
				| TrainingInvalidInputException refusal) {
			if (!this.idempotency.refused(request, refusal, now)) {
				TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
			}
			throw refusal;
		}
		int version = Objects.requireNonNull(module.getCurrentVersion(), "A PUBLISHED module has a version");
		PracticalSignOffEntity signOff = this.signOffs.saveAndFlush(new PracticalSignOffEntity(providerId, moduleId,
				version, outcome, assessedOn, note, trainerId, now));
		this.records.recordCreated(PracticalSignOffLifecycle.RECORD_TYPE, signOff.id(), PracticalSignOffStatus.RECORDED,
				PracticalSignOffLifecycle.RECORDED_EVENT, trainer);
		if (signOff.isRecordedCompetent()) {
			// May award a level: the provider record's row before this transaction's own AuditLog entry.
			this.recorder.evaluate(providerId, moduleId, this.transitions.currentContent(moduleId));
		}
		this.records.audit(trainer, SIGN_OFF_RECORDED_ACTION, PracticalSignOffLifecycle.RECORD_TYPE, signOff.id(),
				Map.of("providerId", providerId.toString(), "moduleId", moduleId.toString(), "outcome",
						outcome.name()));
		this.idempotency.succeeded(request, signOff.id(), now);
		return view(signOff);
	}

	/** The refusals of a sign-off, all before anything is written. */
	private TrainingModuleEntity checkRecordable(UUID providerId, UUID moduleId, LocalDate assessedOn, Instant now) {
		ProviderCandidateView provider = this.directory.find(providerId)
			.orElseThrow(() -> new ProviderNotFoundException(providerId));
		TrainingModuleEntity module = this.modules.findById(moduleId)
			.orElseThrow(() -> new TrainingModuleNotFoundException(moduleId));
		if (!provider.status().isOpen()) {
			throw new TrainingStateConflictException("The provider's record is closed.");
		}
		if (module.getStatus() != TrainingModuleStatus.PUBLISHED) {
			throw new TrainingStateConflictException("The module is not published.");
		}
		if (!this.transitions.currentContent(moduleId).practicalSignOffRequired()) {
			throw new TrainingStateConflictException("The module needs no practical sign-off.");
		}
		if (assessedOn.isAfter(LocalDate.ofInstant(now, this.records.timeZone()))) {
			throw new TrainingInvalidInputException("/assessedOn", "in_future");
		}
		return module;
	}

	/**
	 * Voids a RECORDED sign-off recorded in error; a completion resting on it is withdrawn. The
	 * reason stays on the sign-off, never in the AuditLog.
	 * @throws PracticalSignOffNotFoundException for a sign-off that is not the provider's
	 * @throws TrainingStateConflictException for a VOIDED sign-off, or while an ACTIVE certification
	 * award rests on the completion that rests on it
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional
	public PracticalSignOffView voidSignOff(UUID providerId, UUID signOffId, String reason, Actor staff) {
		MarketScope.require();
		this.locks.lock(providerId);
		PracticalSignOffEntity signOff = this.signOffs.findForUpdate(signOffId)
			.filter(found -> found.getProviderId().equals(providerId))
			.orElseThrow(() -> new PracticalSignOffNotFoundException(signOffId));
		boolean noActiveAward = !this.recorder
			.activeAwardRestsOn(this.completions.findBySignOffIdAndStatus(signOffId, TrainingCompletionStatus.COMPLETED));
		// The table decides first (409 before anything is written); the void's facts follow.
		TrainingRecords.apply(PracticalSignOffLifecycle.TABLE, signOff.getStatus(), PracticalSignOffLifecycle.Event.VOID,
				staff, new PracticalSignOffLifecycle.Context(noActiveAward));
		signOff.voided(this.records.now(), TrainingActorView.staffId(staff), reason);
		this.transitions.changeSignOff(signOff, PracticalSignOffLifecycle.Event.VOID, staff,
				new PracticalSignOffLifecycle.Context(noActiveAward));
		this.records.audit(staff, SIGN_OFF_VOIDED_ACTION, PracticalSignOffLifecycle.RECORD_TYPE, signOff.id(),
				Map.of("providerId", providerId.toString(), "moduleId", signOff.getModuleId().toString()));
		return view(signOff);
	}

	/**
	 * Voids an ISSUED or SUBMITTED attempt: it no longer counts, as a pass, a failure or a retake,
	 * and a completion resting on it is withdrawn. The reason stays on the attempt, never in the
	 * AuditLog.
	 * @throws QuizAttemptNotFoundException for an attempt that is not the provider's
	 * @throws TrainingStateConflictException for an EXPIRED or VOIDED attempt, or while an ACTIVE
	 * certification award rests on the completion that rests on it
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional
	public AdminQuizAttemptView voidAttempt(UUID providerId, UUID attemptId, String reason, Actor staff) {
		MarketScope.require();
		this.locks.lock(providerId);
		QuizAttemptEntity attempt = this.attempts.findForUpdate(attemptId)
			.filter(found -> found.getProviderId().equals(providerId))
			.orElseThrow(() -> new QuizAttemptNotFoundException(attemptId));
		boolean noActiveAward = !this.recorder
			.activeAwardRestsOn(this.completions.findByAttemptIdAndStatus(attemptId, TrainingCompletionStatus.COMPLETED));
		QuizAttemptLifecycle.Context context = new QuizAttemptLifecycle.Context(
				this.records.now().isBefore(attempt.getExpiresAt()), noActiveAward);
		// The table decides first (409 before anything is written); the void's facts follow.
		TrainingRecords.apply(QuizAttemptLifecycle.TABLE, attempt.getStatus(), QuizAttemptLifecycle.Event.VOID, staff,
				context);
		attempt.voided(this.records.now(), TrainingActorView.staffId(staff), reason);
		this.transitions.changeAttempt(attempt, QuizAttemptLifecycle.Event.VOID, staff, context);
		this.records.audit(staff, ATTEMPT_VOIDED_ACTION, QuizAttemptLifecycle.RECORD_TYPE, attempt.id(),
				Map.of("providerId", providerId.toString(), "moduleId", attempt.getModuleId().toString()));
		return TrainingRecordService.view(attempt, moduleCode(attempt.getModuleId()));
	}

	private String moduleCode(UUID moduleId) {
		return this.modules.findById(moduleId).map(TrainingModuleEntity::getCode).orElseThrow();
	}

	PracticalSignOffView view(PracticalSignOffEntity signOff) {
		return TrainingRecordService.view(signOff, moduleCode(signOff.getModuleId()));
	}

}
