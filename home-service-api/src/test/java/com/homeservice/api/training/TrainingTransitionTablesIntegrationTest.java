package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.PASSING;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;

/**
 * The training module's transition tables, every row, guard, disallowed actor and missing
 * (state, event) pair, run against the database through {@link TrainingTransitions}, the code every
 * service changes a status with. The result is read back from the stored status and its history,
 * and the side effects from what they did: the expiry timer cancelled and the completion recorded.
 */
@IntegrationTest
class TrainingTransitionTablesIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final TransitionTableTestFactory.Fixtures<TrainingModuleStatus, TrainingModuleLifecycle.Event, TrainingModuleLifecycle.Context> MODULE_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public TrainingModuleLifecycle.Context passingContext(
				Transition<TrainingModuleStatus, TrainingModuleLifecycle.Event, TrainingModuleLifecycle.Context> row) {
			return TrainingModuleLifecycle.Context.READY;
		}

		@Override
		public Optional<TrainingModuleLifecycle.Context> failingContext(
				Transition<TrainingModuleStatus, TrainingModuleLifecycle.Event, TrainingModuleLifecycle.Context> row) {
			return Optional.of(new TrainingModuleLifecycle.Context(false, false));
		}

		@Override
		public TrainingModuleLifecycle.Context anyContext(TrainingModuleStatus state,
				TrainingModuleLifecycle.Event event) {
			return TrainingModuleLifecycle.Context.READY;
		}

	};

	static final TransitionTableTestFactory.Fixtures<QuizAttemptStatus, QuizAttemptLifecycle.Event, QuizAttemptLifecycle.Context> ATTEMPT_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public QuizAttemptLifecycle.Context passingContext(
				Transition<QuizAttemptStatus, QuizAttemptLifecycle.Event, QuizAttemptLifecycle.Context> row) {
			// Submitting needs the answers before the expiry; expiring needs the expiry reached; voiding no
			// ACTIVE award on the completion.
			return new QuizAttemptLifecycle.Context(row.event() == QuizAttemptLifecycle.Event.SUBMIT, true);
		}

		@Override
		public Optional<QuizAttemptLifecycle.Context> failingContext(
				Transition<QuizAttemptStatus, QuizAttemptLifecycle.Event, QuizAttemptLifecycle.Context> row) {
			return Optional.of(switch (row.event()) {
				case SUBMIT -> new QuizAttemptLifecycle.Context(false, true);
				case EXPIRE -> new QuizAttemptLifecycle.Context(true, true);
				case VOID -> new QuizAttemptLifecycle.Context(true, false);
			});
		}

		@Override
		public QuizAttemptLifecycle.Context anyContext(QuizAttemptStatus state, QuizAttemptLifecycle.Event event) {
			return new QuizAttemptLifecycle.Context(event == QuizAttemptLifecycle.Event.SUBMIT, true);
		}

	};

	static final TransitionTableTestFactory.Fixtures<CertificationAwardStatus, CertificationAwardLifecycle.Event, CertificationAwardLifecycle.Context> AWARD_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public CertificationAwardLifecycle.Context passingContext(
				Transition<CertificationAwardStatus, CertificationAwardLifecycle.Event, CertificationAwardLifecycle.Context> row) {
			return new CertificationAwardLifecycle.Context(true, true);
		}

		@Override
		public Optional<CertificationAwardLifecycle.Context> failingContext(
				Transition<CertificationAwardStatus, CertificationAwardLifecycle.Event, CertificationAwardLifecycle.Context> row) {
			return Optional.of(new CertificationAwardLifecycle.Context(false, false));
		}

		@Override
		public CertificationAwardLifecycle.Context anyContext(CertificationAwardStatus state,
				CertificationAwardLifecycle.Event event) {
			return new CertificationAwardLifecycle.Context(true, true);
		}

	};

	static final TransitionTableTestFactory.Fixtures<PracticalSignOffStatus, PracticalSignOffLifecycle.Event, PracticalSignOffLifecycle.Context> SIGN_OFF_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public PracticalSignOffLifecycle.Context passingContext(
				Transition<PracticalSignOffStatus, PracticalSignOffLifecycle.Event, PracticalSignOffLifecycle.Context> row) {
			return new PracticalSignOffLifecycle.Context(true);
		}

		@Override
		public Optional<PracticalSignOffLifecycle.Context> failingContext(
				Transition<PracticalSignOffStatus, PracticalSignOffLifecycle.Event, PracticalSignOffLifecycle.Context> row) {
			return Optional.of(new PracticalSignOffLifecycle.Context(false));
		}

		@Override
		public PracticalSignOffLifecycle.Context anyContext(PracticalSignOffStatus state,
				PracticalSignOffLifecycle.Event event) {
			return new PracticalSignOffLifecycle.Context(true);
		}

	};

	static final TransitionTableTestFactory.Fixtures<TrainingCompletionStatus, TrainingCompletionLifecycle.Event, TrainingCompletionLifecycle.Context> COMPLETION_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public TrainingCompletionLifecycle.Context passingContext(
				Transition<TrainingCompletionStatus, TrainingCompletionLifecycle.Event, TrainingCompletionLifecycle.Context> row) {
			return TrainingCompletionLifecycle.Context.NONE;
		}

		@Override
		public Optional<TrainingCompletionLifecycle.Context> failingContext(
				Transition<TrainingCompletionStatus, TrainingCompletionLifecycle.Event, TrainingCompletionLifecycle.Context> row) {
			return Optional.empty();
		}

		@Override
		public TrainingCompletionLifecycle.Context anyContext(TrainingCompletionStatus state,
				TrainingCompletionLifecycle.Event event) {
			return TrainingCompletionLifecycle.Context.NONE;
		}

		/** Only the training module withdraws a completion, as the system actor it records. */
		@Override
		public Actor actor(ActorType type) {
			return type == ActorType.SYSTEM ? TrainingRecords.system()
					: TransitionTableTestFactory.Fixtures.super.actor(type);
		}

	};

	static final TransitionTableTestFactory.Fixtures<CertificationPathChangeStatus, CertificationPathChangeLifecycle.Event, CertificationPathChangeLifecycle.Context> PATH_CHANGE_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public CertificationPathChangeLifecycle.Context passingContext(
				Transition<CertificationPathChangeStatus, CertificationPathChangeLifecycle.Event, CertificationPathChangeLifecycle.Context> row) {
			return new CertificationPathChangeLifecycle.Context(true);
		}

		@Override
		public Optional<CertificationPathChangeLifecycle.Context> failingContext(
				Transition<CertificationPathChangeStatus, CertificationPathChangeLifecycle.Event, CertificationPathChangeLifecycle.Context> row) {
			return Optional.of(new CertificationPathChangeLifecycle.Context(false));
		}

		@Override
		public CertificationPathChangeLifecycle.Context anyContext(CertificationPathChangeStatus state,
				CertificationPathChangeLifecycle.Event event) {
			return new CertificationPathChangeLifecycle.Context(true);
		}

		/** Staff decide as the checker; {@link TrainingFixtures#STAFF} proposes every change. */
		@Override
		public Actor actor(ActorType type) {
			return type == ActorType.STAFF ? TrainingFixtures.CHECKER
					: TransitionTableTestFactory.Fixtures.super.actor(type);
		}

	};

	@Autowired
	ApplicationContext context;

	@Autowired
	PracticalSignOffRepository signOffs;

	@Autowired
	TrainingCompletionRepository completions;

	@Autowired
	TrainingCompletionRecorder recorder;

	@Autowired
	CertificationAwards engine;

	@Autowired
	CertificationAwardRepository awards;

	@Autowired
	ProviderTrainingLocks locks;

	@Autowired
	TestClock clock;

	@Autowired
	TrainingTransitions transitions;

	@Autowired
	TrainingModuleRepository modules;

	@Autowired
	QuizAttemptRepository attempts;

	TrainingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@TestFactory
	Stream<DynamicNode> theModuleTable() {
		return TransitionTableTestFactory.forTable(TrainingModuleLifecycle.TABLE, MODULE_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = moduleIn(from);
				int entries = timeline(TrainingModuleLifecycle.RECORD_TYPE, id).size();

				TransitionResult<TrainingModuleStatus, TrainingModuleLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> {
							TrainingModuleEntity module = this.modules.findById(id).orElseThrow();
							// As the services do: the facts of a publication or retirement are stored with the status.
							if (event == TrainingModuleLifecycle.Event.PUBLISH) {
								Integer current = module.getCurrentVersion();
								module.published((current == null) ? 1 : current + 1, NOW);
							}
							else {
								module.retired(NOW, TrainingFixtures.STAFF_ID, "Test reason");
							}
							return this.transitions.changeModule(module, event, actor, context);
						}));

				StatusHistoryEntry entry = lastEntry(TrainingModuleLifecycle.RECORD_TYPE, id, entries, from.name(), event);
				TrainingModuleStatus to = TrainingModuleStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("training_modules", id)).isEqualTo(to.name());
				return new TransitionResult<>(TrainingModuleLifecycle.TABLE.name(), from, event, to, entry.actor(),
						List.of());
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theQuizAttemptTable() {
		return TransitionTableTestFactory.forTable(QuizAttemptLifecycle.TABLE, ATTEMPT_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = attemptIn(from);
				int entries = timeline(QuizAttemptLifecycle.RECORD_TYPE, id).size();
				boolean timersOpenBefore = !allCancelled(id);
				long completionsBefore = this.fixtures.count("training_completions", Map.of("attempt_id", id));

				TransitionResult<QuizAttemptStatus, QuizAttemptLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> {
							QuizAttemptEntity attempt = this.attempts.findById(id).orElseThrow();
							if (event == QuizAttemptLifecycle.Event.SUBMIT && attempt.getReceivedAt() == null) {
								// As the service does: the grade is stored first, a counted pass here.
								attempt.submitted(new QuizAttemptEntity.Submission(NOW, "en", QuizOutcome.PASSED, 2, true,
										"[]", new byte[32], "test-key", null, null, null));
							}
							if (event == QuizAttemptLifecycle.Event.VOID) {
								// As the service does: the void's facts are stored first.
								attempt.voided(NOW, TrainingFixtures.STAFF_ID, "Test reason");
							}
							return this.transitions.changeAttempt(attempt, event, actor, context);
						}));

				StatusHistoryEntry entry = lastEntry(QuizAttemptLifecycle.RECORD_TYPE, id, entries, from.name(), event);
				QuizAttemptStatus to = QuizAttemptStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("training_quiz_attempts", id)).isEqualTo(to.name());
				List<SideEffect> observed = new ArrayList<>();
				if (timersOpenBefore && allCancelled(id)) {
					observed.add(QuizAttemptLifecycle.CANCEL_EXPIRY_TIMER);
				}
				if (this.fixtures.count("training_completions", Map.of("attempt_id", id)) > completionsBefore) {
					observed.add(QuizAttemptLifecycle.EVALUATE_COMPLETION);
				}
				if (this.fixtures.count("training_completions", Map.of("attempt_id", id, "status", "WITHDRAWN")) > 0) {
					observed.add(QuizAttemptLifecycle.WITHDRAW_COMPLETION);
				}
				return new TransitionResult<>(QuizAttemptLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> thePracticalSignOffTable() {
		return TransitionTableTestFactory.forTable(PracticalSignOffLifecycle.TABLE, SIGN_OFF_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = signOffIn(from);
				int entries = timeline(PracticalSignOffLifecycle.RECORD_TYPE, id).size();

				TransitionResult<PracticalSignOffStatus, PracticalSignOffLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> {
							PracticalSignOffEntity signOff = this.signOffs.findById(id).orElseThrow();
							signOff.voided(NOW, TrainingFixtures.STAFF_ID, "Test reason");
							return this.transitions.changeSignOff(signOff, event, actor, context);
						}));

				StatusHistoryEntry entry = lastEntry(PracticalSignOffLifecycle.RECORD_TYPE, id, entries, from.name(),
						event);
				PracticalSignOffStatus to = PracticalSignOffStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("training_practical_sign_offs", id)).isEqualTo(to.name());
				List<SideEffect> observed = new ArrayList<>();
				if (this.fixtures.count("training_completions", Map.of("sign_off_id", id, "status", "WITHDRAWN")) > 0) {
					observed.add(PracticalSignOffLifecycle.WITHDRAW_COMPLETION);
				}
				return new TransitionResult<>(PracticalSignOffLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theCompletionTable() {
		return TransitionTableTestFactory.forTable(TrainingCompletionLifecycle.TABLE, COMPLETION_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = completionIn(from);
				int entries = timeline(TrainingCompletionLifecycle.RECORD_TYPE, id).size();

				TransitionResult<TrainingCompletionStatus, TrainingCompletionLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> {
							TrainingCompletionEntity completion = this.completions.findById(id).orElseThrow();
							TransitionResult<TrainingCompletionStatus, TrainingCompletionLifecycle.Event> result = TrainingRecords
								.apply(TrainingCompletionLifecycle.TABLE, completion.getStatus(), event, actor, context);
							this.recorder.withdraw(completion, this.transitions.currentContent(completion.getModuleId()));
							return result;
						}));

				StatusHistoryEntry entry = lastEntry(TrainingCompletionLifecycle.RECORD_TYPE, id, entries, from.name(),
						event);
				TrainingCompletionStatus to = TrainingCompletionStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("training_completions", id)).isEqualTo(to.name());
				return new TransitionResult<>(TrainingCompletionLifecycle.TABLE.name(), from, event, to, entry.actor(),
						List.of());
			})
			.tests();
	}

	/** A sign-off of a fresh sign-off-only module, COMPETENT so a completion rests on it. */
	private UUID signOffIn(PracticalSignOffStatus status) {
		TrainingModuleView module = this.fixtures.published(false, true);
		Provider provider = this.fixtures.provider();
		UUID id = this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT).id();
		if (status == PracticalSignOffStatus.VOIDED) {
			inEthiopia(() -> this.fixtures.signOffs.voidSignOff(provider.id(), id, "Test reason", TrainingFixtures.STAFF));
		}
		return id;
	}

	/** A completion of a fresh quiz module, by passing it. */
	private UUID completionIn(TrainingCompletionStatus status) {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider provider = this.fixtures.provider();
		UUID attemptId = this.fixtures.pass(provider, module.id()).attemptId();
		UUID id = this.fixtures.jdbc.sql("select id from training_completions where provider_id = :id")
			.param("id", provider.id())
			.query(UUID.class)
			.single();
		if (status == TrainingCompletionStatus.WITHDRAWN) {
			inEthiopia(() -> this.fixtures.signOffs.voidAttempt(provider.id(), attemptId, "Test reason",
					TrainingFixtures.STAFF));
		}
		return id;
	}

	private boolean allCancelled(UUID attemptId) {
		return this.fixtures.timersOf(attemptId).stream().allMatch(timer -> timer.status() == TimerStatus.CANCELLED);
	}

	@TestFactory
	Stream<DynamicNode> theCertificationAwardTable() {
		return TransitionTableTestFactory.forTable(CertificationAwardLifecycle.TABLE, AWARD_FIXTURES)
			.executor((from, event, actor, context) -> {
				CertificationAwardView created = awardIn(from);
				UUID id = created.id();
				int entries = timeline(CertificationAwardLifecycle.RECORD_TYPE, id).size();
				String levelBefore = this.fixtures.levelOf(created.providerId(), TrainingFixtures.SKILL);

				TransitionResult<CertificationAwardStatus, CertificationAwardLifecycle.Event> applied = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> change(id, event, actor, context)));

				StatusHistoryEntry entry = lastEntry(CertificationAwardLifecycle.RECORD_TYPE, id, entries, from.name(),
						event);
				CertificationAwardStatus to = CertificationAwardStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.to());
				assertThat(this.fixtures.statusOf("training_certification_awards", id)).isEqualTo(to.name());
				List<SideEffect> observed = new ArrayList<>();
				if (this.fixtures.expiryTimersOf(id).stream().allMatch(timer -> timer.status() == TimerStatus.CANCELLED)) {
					observed.add(CertificationAwardLifecycle.CANCEL_EXPIRY_TIMER);
				}
				if (graceTimersOf(id).stream().allMatch(timer -> timer.status() == TimerStatus.CANCELLED)) {
					observed.add(CertificationAwardLifecycle.CANCEL_GRACE_TIMERS);
				}
				if (!java.util.Objects.equals(levelBefore,
						this.fixtures.levelOf(created.providerId(), TrainingFixtures.SKILL))) {
					observed.add(CertificationAwardLifecycle.SET_PROVIDER_LEVEL);
				}
				return new TransitionResult<>(CertificationAwardLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	private TransitionResult<CertificationAwardStatus, CertificationAwardLifecycle.Event> change(UUID awardId,
			CertificationAwardLifecycle.Event event, com.homeservice.api.shared.statemachine.Actor actor,
			CertificationAwardLifecycle.Context context) {
		// As the services do: the provider's lock, then the award's row.
		this.locks.lock(this.awards.findProviderIdById(awardId).orElseThrow());
		CertificationAwardEntity award = this.awards.findForUpdate(awardId).orElseThrow();
		CertificationAwardStatus from = award.getStatus();
		this.engine.change(award, event, actor, context,
				new CertificationAwards.Revocation(TrainingFixtures.STAFF_ID, "Test reason"));
		return new TransitionResult<>(CertificationAwardLifecycle.TABLE.name(), from, event, award.getStatus(), actor,
				List.of());
	}

	private List<com.homeservice.api.shared.timers.Timer> graceTimersOf(UUID awardId) {
		return inEthiopia(() -> this.fixtures.timers.findByTarget(CertificationGrace.target(awardId)))
			.stream()
			.filter(timer -> timer.action().equals(CertificationGrace.ACTION))
			.toList();
	}

	/**
	 * An award of level-1 of a fresh module, valid for 12 months (so it has an expiry timer) and
	 * with a grace timer (as after a path change that added a module), made by passing the module,
	 * and ended as asked through the engine.
	 */
	private CertificationAwardView awardIn(CertificationAwardStatus status) {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(TrainingFixtures.SKILL, TrainingFixtures.level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();
		this.fixtures.inTransaction(() -> this.fixtures.timers
			.schedule(CertificationGrace.timer(award.id(), 99, NOW.plusSeconds(86_400), List.of(module.id()))));
		switch (status) {
			case ACTIVE -> {
			}
			case REVOKED -> this.fixtures.inTransaction(() -> change(award.id(), CertificationAwardLifecycle.Event.REVOKE,
					TrainingFixtures.STAFF, new CertificationAwardLifecycle.Context(true)));
			case EXPIRED -> this.fixtures.inTransaction(() -> change(award.id(), CertificationAwardLifecycle.Event.EXPIRE,
					TrainingRecords.system(), new CertificationAwardLifecycle.Context(true)));
		}
		return award;
	}

	@TestFactory
	Stream<DynamicNode> theCertificationPathChangeTable() {
		return TransitionTableTestFactory.forTable(CertificationPathChangeLifecycle.TABLE, PATH_CHANGE_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = changeIn(from);
				int entries = timeline(CertificationPathChangeLifecycle.RECORD_TYPE, id).size();
				// A failing guard is the proposer approving their own change.
				Actor acting = (actor.type() == ActorType.STAFF && !context.approverIsNotMaker()) ? TrainingFixtures.STAFF
						: actor;

				unwrapRejection(() -> {
					try {
						return (event == CertificationPathChangeLifecycle.Event.APPROVE)
								? this.fixtures.paths.approve(id, acting)
								: this.fixtures.paths.reject(id, "Test reason", acting);
					}
					catch (AccessNotPermittedException denied) {
						// The service answers the proposer with 403 before the table, and changes nothing;
						// the table refuses the same approval.
						assertThat(this.fixtures.statusOf("training_certification_path_changes", id))
							.isEqualTo(from.name());
						return CertificationPathChangeLifecycle.TABLE.apply(from, event, acting, context);
					}
				});

				StatusHistoryEntry entry = lastEntry(CertificationPathChangeLifecycle.RECORD_TYPE, id, entries,
						from.name(), event);
				CertificationPathChangeStatus to = CertificationPathChangeStatus.valueOf(entry.newStatus());
				assertThat(this.fixtures.statusOf("training_certification_path_changes", id)).isEqualTo(to.name());
				return new TransitionResult<>(CertificationPathChangeLifecycle.TABLE.name(), from, event, to,
						entry.actor(), List.of());
			})
			.tests();
	}

	/** A change of the seed skill's path in the status asked, proposed by STAFF, decided by CHECKER. */
	private UUID changeIn(CertificationPathChangeStatus status) {
		// One pending change per skill: withdraw the one an earlier case left.
		inEthiopia(() -> this.fixtures.paths.pendingChanges())
			.forEach(change -> inEthiopia(() -> this.fixtures.paths.reject(change.id(), "Test reason", TrainingFixtures.CHECKER)));
		long version = this.fixtures.pathOf(TrainingFixtures.SKILL).lockVersion();
		UUID id = inEthiopia(() -> this.fixtures.paths.propose(TrainingFixtures.SKILL, version, List.of(), null,
				TrainingFixtures.STAFF))
			.id();
		switch (status) {
			case PENDING_APPROVAL -> {
			}
			case APPROVED -> inEthiopia(() -> this.fixtures.paths.approve(id, TrainingFixtures.CHECKER));
			case REJECTED -> inEthiopia(() -> this.fixtures.paths.reject(id, "Test reason", TrainingFixtures.CHECKER));
		}
		return id;
	}

	private UUID moduleIn(TrainingModuleStatus status) {
		return switch (status) {
			case DRAFT -> this.fixtures.draft(TrainingFixtures.uniqueCode("test-table"), false).id();
			case PUBLISHED -> this.fixtures.published(true, false).id();
			case RETIRED -> this.fixtures.retire(this.fixtures.published(true, false).id()).id();
		};
	}

	private UUID attemptIn(QuizAttemptStatus status) {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider provider = this.fixtures.provider();
		UUID id = this.fixtures.issue(provider, module.id(), 1).attemptId();
		switch (status) {
			case ISSUED -> {
			}
			case SUBMITTED -> this.fixtures.submit(provider, id, PASSING);
			case EXPIRED, VOIDED -> this.fixtures.force("training_quiz_attempts", QuizAttemptLifecycle.RECORD_TYPE, id,
					status.name());
		}
		return id;
	}

	private StatusHistoryEntry lastEntry(String recordType, UUID id, int entriesBefore, String from, Enum<?> event) {
		List<StatusHistoryEntry> timeline = timeline(recordType, id);
		assertThat(timeline).hasSize(entriesBefore + 1);
		StatusHistoryEntry entry = timeline.getLast();
		assertThat(entry.previousStatus()).isEqualTo(from);
		assertThat(entry.event()).isEqualToIgnoringCase(event.name());
		return entry;
	}

	private List<StatusHistoryEntry> timeline(String recordType, UUID recordId) {
		return inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, recordType, recordId));
	}

	/** Lets the table's rejection through, as the generated tests expect it. */
	private static <T> T unwrapRejection(Supplier<T> operation) {
		try {
			return inEthiopia(operation);
		}
		catch (TrainingStateConflictException conflict) {
			if (conflict.getCause() instanceof TransitionRejectedException rejection) {
				throw rejection;
			}
			throw conflict;
		}
	}

}
