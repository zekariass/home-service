package com.homeservice.api.training;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderService;
import com.homeservice.api.provider.ProviderView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.LessonViewEntity;
import com.homeservice.api.training.persistence.LessonViewRepository;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * Providers' training records for staff (training.yaml {@code listAdminTrainingSignOffQueue},
 * {@code getAdminProviderTrainingRecord}, {@code listAdminProviderQuizAttempts}). Read only. Names
 * and references come from the provider module.
 */
@Service
public class TrainingRecordService {

	private final TrainingModuleRepository modules;

	private final QuizAttemptRepository attempts;

	private final LessonViewRepository views;

	private final PracticalSignOffRepository signOffs;

	private final TrainingCompletionRepository completions;

	private final CertificationAwardRepository awards;

	private final CertificationPaths paths;

	private final TrainingTransitions transitions;

	private final ProviderDirectory directory;

	private final ProviderService providers;

	private final TrainingRecords records;

	TrainingRecordService(TrainingModuleRepository modules, QuizAttemptRepository attempts, LessonViewRepository views,
			PracticalSignOffRepository signOffs, TrainingCompletionRepository completions,
			CertificationAwardRepository awards, CertificationPaths paths, TrainingTransitions transitions,
			ProviderDirectory directory, ProviderService providers, TrainingRecords records) {
		this.modules = modules;
		this.attempts = attempts;
		this.views = views;
		this.signOffs = signOffs;
		this.completions = completions;
		this.awards = awards;
		this.paths = paths;
		this.transitions = transitions;
		this.directory = directory;
		this.providers = providers;
		this.records = records;
	}

	/**
	 * Who is waiting for a practical sign-off (training.yaml "PRACTICAL SIGN-OFF"): for each
	 * PUBLISHED module that needs one, the providers with an open record and no RECORDED, COMPETENT
	 * sign-off of it who have a counted PASSED attempt of it, or, for a module without a quiz, a
	 * lesson view of it. Oldest {@code waitingSince} first.
	 * @throws TrainingInvalidCursorException for a cursor that is not this list's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public TrainingSignOffQueueView queue(@Nullable UUID moduleId, @Nullable String cursor, int limit) {
		MarketScope.require();
		List<String> decoded = TrainingCursor.decode(cursor, 3);
		Waiting after = (decoded == null) ? null : Waiting.of(decoded);
		List<Waiting> waiting = new ArrayList<>();
		for (TrainingModuleEntity module : this.modules.findByStatusOrderByCodeAsc(TrainingModuleStatus.PUBLISHED)) {
			if (moduleId != null && !module.id().equals(moduleId)) {
				continue;
			}
			TrainingModuleContent content = this.transitions.currentContent(module.id());
			if (!content.practicalSignOffRequired()) {
				continue;
			}
			Map<UUID, Instant> since = new HashMap<>();
			if (content.quiz() != null) {
				this.attempts.findByModuleIdAndStatus(module.id(), QuizAttemptStatus.SUBMITTED)
					.stream()
					.filter(QuizAttemptEntity::isCountedPass)
					.forEach(pass -> since.merge(pass.getProviderId(), Objects.requireNonNull(pass.getReceivedAt()),
							TrainingRecordService::earlier));
			}
			else {
				this.views.findByModuleId(module.id())
					.forEach(view -> since.merge(view.getProviderId(), view.getReceivedAt(), TrainingRecordService::earlier));
			}
			this.signOffs.findByModuleId(module.id())
				.stream()
				.filter(PracticalSignOffEntity::isRecordedCompetent)
				.forEach(signOff -> since.remove(signOff.getProviderId()));
			since.forEach((providerId, at) -> waiting.add(new Waiting(at, providerId, module.id())));
		}
		Map<UUID, ProviderCandidateView> open = this.directory
			.findByIds(waiting.stream().map(Waiting::providerId).distinct().toList())
			.stream()
			.filter(provider -> provider.status().isOpen())
			.collect(Collectors.toMap(ProviderCandidateView::id, Function.identity()));
		List<Waiting> sorted = waiting.stream()
			.filter(entry -> open.containsKey(entry.providerId()))
			.sorted(Waiting.ORDER)
			.filter(entry -> after == null || Waiting.ORDER.compare(entry, after) > 0)
			.toList();
		List<Waiting> page = sorted.subList(0, Math.min(limit, sorted.size()));
		Map<UUID, TrainingModuleRefView> refs = this.paths.moduleRefs(page.stream().map(Waiting::moduleId).toList());
		List<TrainingSignOffQueueView.Item> items = page.stream().map(entry -> {
			ProviderView provider = provider(entry.providerId());
			return new TrainingSignOffQueueView.Item(provider.id(), provider.reference(), provider.fullName(),
					provider.status(), Objects.requireNonNull(refs.get(entry.moduleId())), entry.since());
		}).toList();
		String next = (sorted.size() > limit) ? page.getLast().cursor() : null;
		return new TrainingSignOffQueueView(items, next);
	}

	/**
	 * A provider's training and certification record: their modules started, by code, their
	 * sign-offs and awards, newest first, and the levels their provider record holds.
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public ProviderTrainingRecordView record(UUID providerId) {
		MarketScope.require();
		ProviderView provider = provider(providerId);
		List<LessonViewEntity> viewed = this.views.findByProviderIdOrderByReceivedAtAscLessonIdAsc(providerId);
		List<QuizAttemptEntity> attempted = this.attempts.findByProviderIdOrderByIssuedAtDesc(providerId);
		List<TrainingCompletionEntity> completed = this.completions.findByProviderIdOrderByCompletedAtDescIdDesc(providerId);
		List<PracticalSignOffEntity> signedOff = this.signOffs.findByProviderIdOrderByRecordedAtDescIdDesc(providerId);
		List<TrainingCompletionEntity> current = completed.stream()
			.filter(c -> c.getStatus() == TrainingCompletionStatus.COMPLETED)
			.toList();
		ProviderTrainingState state = new ProviderTrainingState(viewed, attempted, current, signedOff,
				TrainingCompletionRecorder.refresherDueModules(current,
						this.awards.findByProviderIdOrderByAwardedAtDescIdDesc(providerId)),
				this.records.settings(), this.records.now());
		Set<UUID> started = new LinkedHashSet<>();
		viewed.forEach(view -> started.add(view.getModuleId()));
		attempted.forEach(attempt -> started.add(attempt.getModuleId()));
		signedOff.forEach(signOff -> started.add(signOff.getModuleId()));
		completed.forEach(completion -> started.add(completion.getModuleId()));
		Map<UUID, TrainingModuleRefView> refs = this.paths.moduleRefs(started);
		List<ProviderTrainingRecordView.ModuleProgress> progress = refs.values()
			.stream()
			.sorted(Comparator.comparing(TrainingModuleRefView::code))
			.map(ref -> progress(ref, state, completed))
			.toList();
		return new ProviderTrainingRecordView(
				new ProviderTrainingRecordView.Provider(provider.id(), provider.reference(), provider.fullName(),
						provider.status()),
				progress, signedOff.stream().map(signOff -> view(signOff, refs.get(signOff.getModuleId()).code())).toList(),
				this.awards.findByProviderIdOrderByAwardedAtDescIdDesc(providerId)
					.stream()
					.map(CertificationAwardService::view)
					.toList(),
				provider.skills()
					.stream()
					.map(skill -> new ProviderTrainingRecordView.SkillLevel(skill.code(), skill.certificationLevel()))
					.toList());
	}

	private ProviderTrainingRecordView.ModuleProgress progress(TrainingModuleRefView ref, ProviderTrainingState state,
			List<TrainingCompletionEntity> completedNewestFirst) {
		UUID moduleId = ref.moduleId();
		MyTrainingProgressView mine = state.progress(moduleId, this.transitions.currentContent(moduleId));
		List<QuizAttemptEntity> submitted = state.submitted(moduleId);
		long expired = state.attempts(moduleId)
			.stream()
			.filter(attempt -> attempt.getStatus() == QuizAttemptStatus.EXPIRED)
			.count();
		ProviderTrainingRecordView.SignOffSummary latestSignOff = state.latestSignOff(moduleId)
			.map(signOff -> new ProviderTrainingRecordView.SignOffSummary(signOff.id(), signOff.getOutcome(),
					signOff.getAssessedOn()))
			.orElse(null);
		// The COMPLETED completion, or else the latest withdrawn one.
		TrainingCompletionView completion = completedNewestFirst.stream()
			.filter(found -> found.getModuleId().equals(moduleId))
			.min(Comparator.comparing((TrainingCompletionEntity found) -> found.getStatus() != TrainingCompletionStatus.COMPLETED))
			.map(found -> new TrainingCompletionView(found.id(), found.getProviderId(), moduleId, ref.code(),
					found.getStatus(), found.getCompletedAt(), found.getAttemptId(), found.getWithdrawnAt(),
					found.getSignOffId()))
			.orElse(null);
		return new ProviderTrainingRecordView.ModuleProgress(ref, mine.status(), mine.viewedLessonIds().size(),
				submitted.size(), (int) expired, state.open(moduleId).map(QuizAttemptEntity::id).orElse(null),
				submitted.isEmpty() ? null : submitted.getLast().getOutcome(), latestSignOff, completion);
	}

	/**
	 * A page of the provider's quiz attempts, newest first, with their answers.
	 * @throws ProviderNotFoundException for a provider that is not the market's
	 * @throws TrainingInvalidCursorException for a cursor that is not this list's
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public AdminQuizAttemptView.Page attempts(UUID providerId, @Nullable UUID moduleId, @Nullable String cursor,
			int limit) {
		MarketScope.require();
		List<String> after = TrainingCursor.decode(cursor, 2);
		if (this.directory.find(providerId).isEmpty()) {
			throw new ProviderNotFoundException(providerId);
		}
		Comparator<QuizAttemptEntity> newestFirst = Comparator.comparing(QuizAttemptEntity::getIssuedAt)
			.thenComparing(QuizAttemptEntity::id)
			.reversed();
		List<QuizAttemptEntity> sorted = this.attempts.findByProviderIdOrderByIssuedAtDesc(providerId)
			.stream()
			.filter(attempt -> moduleId == null || attempt.getModuleId().equals(moduleId))
			.sorted(newestFirst)
			.filter(attempt -> after == null || isAfter(attempt, after))
			.toList();
		List<QuizAttemptEntity> page = sorted.subList(0, Math.min(limit, sorted.size()));
		Map<UUID, String> codes = this.modules.findAllById(page.stream().map(QuizAttemptEntity::getModuleId).toList())
			.stream()
			.collect(Collectors.toMap(TrainingModuleEntity::id, TrainingModuleEntity::getCode));
		String next = (sorted.size() > limit)
				? TrainingCursor.encode(page.getLast().getIssuedAt(), page.getLast().id()) : null;
		return new AdminQuizAttemptView.Page(
				page.stream().map(attempt -> view(attempt, codes.get(attempt.getModuleId()))).toList(), next);
	}

	/** Whether the attempt comes after the cursor in newest-first order. */
	private static boolean isAfter(QuizAttemptEntity attempt, List<String> cursor) {
		try {
			Instant issuedAt = Instant.parse(cursor.get(0));
			UUID id = UUID.fromString(cursor.get(1));
			int byTime = attempt.getIssuedAt().compareTo(issuedAt);
			return byTime < 0 || (byTime == 0 && attempt.id().compareTo(id) < 0);
		}
		catch (RuntimeException ex) {
			throw new TrainingInvalidCursorException();
		}
	}

	private ProviderView provider(UUID providerId) {
		// The provider module's record, nothing withheld: only the reference, name, status and skills are used.
		return this.providers.get(providerId, ProviderAccess.BACKEND, TrainingRecords.system());
	}

	static AdminQuizAttemptView view(QuizAttemptEntity attempt, String moduleCode) {
		AdminQuizAttemptView.Submission submission = null;
		if (attempt.getReceivedAt() != null) {
			submission = new AdminQuizAttemptView.Submission(attempt.getReceivedAt(),
					Objects.requireNonNull(attempt.getLanguage()), Objects.requireNonNull(attempt.getOutcome()),
					Objects.requireNonNull(attempt.getCorrectCount()), attempt.getQuestionCount(),
					attempt.getPassMarkPercent(), Boolean.TRUE.equals(attempt.getCountsTowardCompletion()),
					ContentCodec.readAnswers(Objects.requireNonNull(attempt.getAnswers()))
						.stream()
						.map(answer -> new AdminQuizAttemptView.Answer(answer.questionId(), answer.optionIds(),
								answer.correct()))
						.toList(),
					attempt.getClaimedStartedAt(), attempt.getClaimedCompletedAt(), attempt.getClaimedTakenOffline());
		}
		UUID voidedBy = attempt.getVoidedByStaffId();
		return new AdminQuizAttemptView(attempt.id(), attempt.getProviderId(), attempt.getModuleId(), moduleCode,
				attempt.getModuleVersion(), attempt.getStatus(), attempt.getIssuedAt(), attempt.getExpiresAt(), submission,
				(voidedBy == null) ? null : TrainingActorView.staff(voidedBy), attempt.getVoidedAt(),
				attempt.getVoidReason());
	}

	static PracticalSignOffView view(PracticalSignOffEntity signOff, String moduleCode) {
		UUID voidedBy = signOff.getVoidedByStaffId();
		return new PracticalSignOffView(signOff.id(), signOff.getProviderId(), signOff.getModuleId(), moduleCode,
				signOff.getModuleVersion(), signOff.getOutcome(), signOff.getAssessedOn(),
				TrainingActorView.staff(signOff.getTrainerStaffId()), signOff.getRecordedAt(), signOff.getNote(),
				signOff.getStatus(), (voidedBy == null) ? null : TrainingActorView.staff(voidedBy), signOff.getVoidedAt(),
				signOff.getVoidReason());
	}

	private static Instant earlier(Instant first, Instant second) {
		return first.isBefore(second) ? first : second;
	}

	/** A provider waiting for a module's sign-off since a time, in the queue's order. */
	private record Waiting(Instant since, UUID providerId, UUID moduleId) {

		static final Comparator<Waiting> ORDER = Comparator.comparing(Waiting::since)
			.thenComparing(Waiting::providerId)
			.thenComparing(Waiting::moduleId);

		static Waiting of(List<String> cursor) {
			try {
				return new Waiting(Instant.parse(cursor.get(0)), UUID.fromString(cursor.get(1)),
						UUID.fromString(cursor.get(2)));
			}
			catch (RuntimeException ex) {
				throw new TrainingInvalidCursorException();
			}
		}

		String cursor() {
			return TrainingCursor.encode(this.since, this.providerId, this.moduleId);
		}

	}

}
