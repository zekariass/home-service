package com.homeservice.api.provider;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.Timers;

/**
 * Provider records for tests, made through the module's services in Ethiopia, with obviously
 * fake names and numbers. Only a document file's row is written directly (its content is the
 * storage tests' concern). {@link #deleteCreated()} removes every provider row; status history
 * and audit entries are append-only and stay.
 */
final class ProviderFixtures {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	/** The Bole coverage zone of the Ethiopian seed data. */
	static final UUID BOLE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	static final UUID STAFF_ID = UUID.fromString("01a2b4f0-0000-7000-8000-00000000f001");

	static final Actor STAFF = Actor.staff(STAFF_ID.toString());

	static final ProviderAccess ALL = ProviderAccess.BACKEND;

	private static final AtomicInteger PHONE_NUMBERS = new AtomicInteger();

	final ProviderService providers;

	final ProviderPipelineService pipeline;

	final ProviderDocumentService documents;

	final ProviderEligibilityService eligibility;

	final ProviderAvailabilityService availability;

	final ProviderLeaveService leave;

	final ProviderAvailabilityQuery availabilityQuery;

	final StatusHistory history;

	final Timers timers;

	final JdbcClient jdbc;

	final ApplicationContext context;

	final Clock clock;

	private final TransactionTemplate transactions;

	ProviderFixtures(ApplicationContext context) {
		this.context = context;
		this.clock = context.getBean(Clock.class);
		this.providers = context.getBean(ProviderService.class);
		this.pipeline = context.getBean(ProviderPipelineService.class);
		this.documents = context.getBean(ProviderDocumentService.class);
		this.eligibility = context.getBean(ProviderEligibilityService.class);
		this.availability = context.getBean(ProviderAvailabilityService.class);
		this.leave = context.getBean(ProviderLeaveService.class);
		this.availabilityQuery = context.getBean(ProviderAvailabilityQuery.class);
		this.history = context.getBean(StatusHistory.class);
		this.timers = context.getBean(Timers.class);
		this.jdbc = context.getBean(JdbcClient.class);
		this.transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
	}

	static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	static String fakePhoneNumber() {
		return "+25190077" + String.format("%04d", PHONE_NUMBERS.incrementAndGet() % 10_000);
	}

	static NewProvider newProvider(String phoneNumber) {
		return new NewProvider(ApplicationChannel.WALK_IN, "Test Provider Alpha", "Alpha", phoneNumber, List.of("am"),
				3, List.of("cleaning"), List.of(BOLE), null, "Test intake");
	}

	ProviderView applicant() {
		return inEthiopia(() -> this.providers.create(newProvider(fakePhoneNumber()), STAFF, ALL));
	}

	/** An ACTIVE record, put there directly (its pipeline is not the availability tests' concern). */
	ProviderView active() {
		UUID id = applicant().id();
		forceStatus(id, ProviderStatus.ACTIVE);
		return inEthiopia(() -> this.providers.get(id, ALL, STAFF));
	}

	LeaveRequestView leaveRequest(UUID providerId, LocalDate startsOn, LocalDate endsOn) {
		return inEthiopia(() -> this.leave.create(providerId, startsOn, endsOn, null, STAFF));
	}

	LeaveRequestView approvedLeave(UUID providerId, LocalDate startsOn, LocalDate endsOn) {
		LeaveRequestView requested = leaveRequest(providerId, startsOn, endsOn);
		return inEthiopia(() -> this.leave.approve(requested.id(), requested.lockVersion(), null, null, STAFF));
	}

	ProviderAvailabilityView weeklyPattern(UUID providerId, List<ProviderAvailabilityView.WeeklySlot> slots) {
		return inEthiopia(() -> this.availability.replaceWeeklyPattern(providerId,
				this.availability.get(providerId).lockVersion(), slots, STAFF));
	}

	long lockVersion(UUID providerId) {
		return inEthiopia(() -> this.providers.get(providerId, ALL, STAFF)).lockVersion();
	}

	ProviderView record(UUID providerId, PipelineStage stage, StageOutcome outcome, @Nullable UUID documentId,
			@Nullable String note) {
		return inEthiopia(() -> this.pipeline.recordStageOutcome(providerId, lockVersion(providerId), stage, outcome,
				documentId, note, STAFF, ALL));
	}

	ProviderDocumentView identityDocumentAwaitingFiles(UUID providerId, @Nullable LocalDate expiresOn) {
		return inEthiopia(() -> this.documents.create(providerId,
				new NewProviderDocument(ProviderDocumentKind.IDENTITY_DOCUMENT, "FAYDA", "TEST-0000", null, expiresOn),
				STAFF, ALL));
	}

	ProviderDocumentView document(ProviderDocumentKind kind, UUID providerId, @Nullable LocalDate expiresOn) {
		return inEthiopia(() -> this.documents.create(providerId, new NewProviderDocument(kind,
				(kind == ProviderDocumentKind.IDENTITY_DOCUMENT) ? "FAYDA" : null, null, null, expiresOn), STAFF, ALL));
	}

	/** A file whose upload passed the storage checks, written directly. */
	UUID addAvailableFile(UUID documentId) {
		UUID id = UuidV7.next();
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				insert into provider_document_files (id, market_id, document_id, stored_file_id, status, content_type,
				    size_bytes, upload_expires_at, uploaded_at, version, created_at, updated_at)
				values (:id, :market, :document, :stored, 'AVAILABLE', 'application/pdf', 1024, :now, :now, 0, :now, :now)
				""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("document", documentId)
			.param("stored", UuidV7.next())
			.param("now", java.sql.Timestamp.from(now))
			.update();
		return id;
	}

	ProviderDocumentView pendingReview(ProviderDocumentKind kind, UUID providerId, @Nullable LocalDate expiresOn) {
		ProviderDocumentView created = document(kind, providerId, expiresOn);
		addAvailableFile(created.id());
		return inEthiopia(() -> this.documents.submit(created.id(), created.lockVersion(), STAFF, ALL));
	}

	ProviderDocumentView verified(ProviderDocumentKind kind, UUID providerId, @Nullable LocalDate expiresOn) {
		ProviderDocumentView pending = pendingReview(kind, providerId, expiresOn);
		return inEthiopia(
				() -> this.documents.verify(pending.id(), pending.lockVersion(), null, null, null, STAFF, ALL));
	}

	/**
	 * Every requirement of activating for cleaning (house-cleaning is in the illustrative
	 * {@code standard} tier): SCREENING_CALL and the tier's checks passed, the identity check on a
	 * verified document expiring on {@code identityExpiresOn}, and the {@code cleaner} skill.
	 */
	ProviderView readyForCleaning(UUID providerId, @Nullable LocalDate identityExpiresOn) {
		for (PipelineStage stage : List.of(PipelineStage.SCREENING_CALL, PipelineStage.INTERVIEW_AND_SKILLS_ASSESSMENT,
				PipelineStage.REFERENCE_CHECKS, PipelineStage.TRAINING)) {
			record(providerId, stage, StageOutcome.PASSED, null, null);
		}
		ProviderDocumentView identity = verified(ProviderDocumentKind.IDENTITY_DOCUMENT, providerId, identityExpiresOn);
		record(providerId, PipelineStage.IDENTITY_AND_DOCUMENT_VERIFICATION, StageOutcome.PASSED, identity.id(), null);
		return inEthiopia(() -> this.pipeline.replaceSkills(providerId, lockVersion(providerId),
				List.of(new SkillEntry("cleaner", "level-1")), null, STAFF, ALL));
	}

	ProviderView activeCleaner(@Nullable LocalDate identityExpiresOn) {
		UUID id = applicant().id();
		readyForCleaning(id, identityExpiresOn);
		return inEthiopia(() -> this.pipeline.activateCategories(id, lockVersion(id), List.of("cleaning"), null, STAFF,
				ALL));
	}

	void forceStatus(UUID providerId, ProviderStatus to) {
		force("providers", ProviderLifecycle.RECORD_TYPE, providerId, to.name());
	}

	void forceDocumentStatus(UUID documentId, ProviderDocumentStatus to) {
		force("provider_documents", DocumentLifecycle.RECORD_TYPE, documentId, to.name());
	}

	void forceLeaveStatus(UUID leaveRequestId, LeaveRequestStatus to) {
		force("provider_leave_requests", LeaveLifecycle.RECORD_TYPE, leaveRequestId, to.name());
	}

	String leaveStatusOf(UUID leaveRequestId) {
		return this.jdbc.sql("select status from provider_leave_requests where id = :id")
			.param("id", leaveRequestId)
			.query(String.class)
			.single();
	}

	/**
	 * Puts a record into a status without going through its transitions, with a history entry so
	 * the next real transition continues the history, as an earlier transition would leave it.
	 */
	private void force(String table, String recordType, UUID recordId, String to) {
		inEthiopia(() -> this.transactions.execute(status -> {
			String from = this.jdbc.sql("select status from " + table + " where id = :id and market_id = :marketId")
				.param("id", recordId)
				.param("marketId", ETHIOPIA)
				.query(String.class)
				.single();
			if (from.equals(to)) {
				return null;
			}
			this.jdbc.sql("update " + table + " set status = :to where id = :id and market_id = :marketId")
				.param("to", to)
				.param("id", recordId)
				.param("marketId", ETHIOPIA)
				.update();
			this.history.recordTransition(new StatusChange(recordType, recordId, ETHIOPIA, from, to, "TEST_SET_UP",
					STAFF, "test-suite", "test set-up", this.clock.instant()));
			return null;
		}));
	}

	<T> T inTransaction(Supplier<T> work) {
		return inEthiopia(() -> this.transactions.execute(status -> work.get()));
	}

	List<Timer> timersOf(UUID documentId) {
		return inEthiopia(() -> this.timers.findByTarget(DocumentExpiryTimers.target(documentId)));
	}

	/** Runs a due timer's handler as the scheduler would: in its market and a transaction. */
	void fire(Timer timer) {
		TimerHandler handler = this.context.getBeansOfType(TimerHandler.class)
			.values()
			.stream()
			.filter(candidate -> candidate.action().equals(timer.action()))
			.findFirst()
			.orElseThrow();
		inEthiopia(() -> this.transactions.execute(status -> {
			handler.handle(timer);
			return null;
		}));
	}

	String statusOf(UUID documentId) {
		return this.jdbc.sql("select status from provider_documents where id = :id")
			.param("id", documentId)
			.query(String.class)
			.single();
	}

	/** Removes every provider row and document timer. Only the provider tests create them. */
	void deleteCreated() {
		this.jdbc.sql("delete from shared_timer where target_type = :type")
			.param("type", DocumentExpiryTimers.TARGET_TYPE)
			.update();
		for (String table : List.of("provider_exception_slots", "provider_availability_exceptions",
				"provider_weekly_slots", "provider_availabilities", "provider_leave_requests", "provider_document_files",
				"provider_stage_records", "provider_documents",
				"provider_skills", "provider_category_activations", "provider_zones", "providers")) {
			this.jdbc.sql("delete from " + table).update();
		}
		this.jdbc.sql("delete from stored_files where owner_type = :type")
			.param("type", ProviderDocumentService.FILE_OWNER_TYPE)
			.update();
	}

}
