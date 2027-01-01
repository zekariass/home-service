package com.homeservice.api.support;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Safeguarding records for tests, in the seeded Ethiopia market, with fake data only: the
 * safeguarding training module ({@code safeguarding-basics}, Q4) and its completions, inserted as
 * the training module would, with their initial StatusHistory; and APPROVED meet-and-greets, made
 * through {@link MeetAndGreetService}. {@link #deleteAll} removes them; the status history, the
 * AuditLog and the access log are append-only and stay.
 */
public final class SafeguardingTestData {

	public static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	public static final String TRAINING_MODULE = "safeguarding-basics";

	private static final Actor SYSTEM = Actor.system("test");

	private final JdbcClient jdbc;

	private final StatusHistory history;

	private final TransactionTemplate transactions;

	private final MeetAndGreetService meetAndGreets;

	private final TestClock clock;

	private final List<UUID> completions = new ArrayList<>();

	private final List<UUID> records = new ArrayList<>();

	private final List<UUID> signOffs = new ArrayList<>();

	private @Nullable UUID createdModule;

	public SafeguardingTestData(ApplicationContext context) {
		this.jdbc = context.getBean(JdbcClient.class);
		this.history = context.getBean(StatusHistory.class);
		this.transactions = context.getBean(TransactionTemplate.class);
		this.meetAndGreets = context.getBean(MeetAndGreetService.class);
		this.clock = context.getBean(TestClock.class);
	}

	/**
	 * Records the provider's COMPLETED completion of the safeguarding module, at {@code at}, resting on
	 * a COMPETENT practical sign-off of the module's first version (each with its history).
	 */
	public void completeTraining(UUID providerId, Instant at) {
		UUID module = module(at);
		UUID signOff = UuidV7.next();
		UUID id = UuidV7.next();
		inTransaction(() -> {
			this.jdbc.sql("""
					insert into training_practical_sign_offs (id, market_id, provider_id, module_id, module_version,
					    outcome, assessed_on, trainer_staff_id, recorded_at, status, version, created_at, updated_at)
					values (:id, :market, :provider, :module, 1, 'COMPETENT', :day, :trainer, :at, 'RECORDED', 0, :at,
					    :at)""")
				.param("id", signOff)
				.param("market", ETHIOPIA)
				.param("provider", providerId)
				.param("module", module)
				.param("day", java.sql.Date.valueOf(at.atZone(java.time.ZoneOffset.UTC).toLocalDate()))
				.param("trainer", UuidV7.next())
				.param("at", Timestamp.from(at))
				.update();
			this.history.recordTransition(new StatusChange("training.practical-sign-off", signOff, ETHIOPIA, null,
					"RECORDED", "RECORD", SYSTEM, "test", null, at));
			this.jdbc.sql("""
					insert into training_completions (id, market_id, provider_id, module_id, status, sign_off_id,
					    completed_at, version, created_at, updated_at)
					values (:id, :market, :provider, :module, 'COMPLETED', :signOff, :at, 0, :at, :at)""")
				.param("id", id)
				.param("market", ETHIOPIA)
				.param("provider", providerId)
				.param("module", module)
				.param("signOff", signOff)
				.param("at", Timestamp.from(at))
				.update();
			this.history.recordTransition(new StatusChange("training.completion", id, ETHIOPIA, null, "COMPLETED",
					"COMPLETE", SYSTEM, "test", null, at));
		});
		this.completions.add(id);
		this.signOffs.add(signOff);
	}

	/**
	 * An APPROVED meet-and-greet of the provider with the household of the agreement: scheduled an
	 * hour from now by {@code recorder}, held and recorded SUITABLE two hours from now, approved by
	 * {@code officer}; the clock is put back afterwards.
	 */
	public MeetAndGreetView approved(UUID providerId, UUID agreementId, Actor recorder, Actor officer) {
		return approved(providerId, agreementId, recorder, officer, MeetAndGreetMode.VIDEO);
	}

	/** As {@link #approved(UUID, UUID, Actor, Actor)}, scheduled and held in this mode. */
	public MeetAndGreetView approved(UUID providerId, UUID agreementId, Actor recorder, Actor officer,
			MeetAndGreetMode mode) {
		MeetAndGreetView held = awaitingApproval(providerId, agreementId, recorder, mode);
		MeetAndGreetView decided = MarketScope.call(ETHIOPIA, () -> this.meetAndGreets.decide(officer, held.id(),
				held.lockVersion(), SafeguardingDecision.APPROVE, null));
		return decided;
	}

	/** As {@link #approved}, left AWAITING_APPROVAL; the recorder also conducted it. */
	public MeetAndGreetView awaitingApproval(UUID providerId, UUID agreementId, Actor recorder) {
		return awaitingApproval(providerId, agreementId, recorder, MeetAndGreetMode.VIDEO);
	}

	private MeetAndGreetView awaitingApproval(UUID providerId, UUID agreementId, Actor recorder,
			MeetAndGreetMode mode) {
		MeetAndGreetView scheduled = scheduled(providerId, agreementId, recorder, mode);
		Instant now = this.clock.instant();
		this.clock.fixAt(now.plus(Duration.ofHours(2)));
		try {
			return MarketScope.call(ETHIOPIA, () -> this.meetAndGreets.recordOutcome(recorder, scheduled.id(),
					scheduled.lockVersion(), MeetAndGreetResult.SUITABLE, scheduled.scheduledStart(),
					mode, UUID.fromString(recorder.id()), null));
		}
		finally {
			this.clock.fixAt(now);
		}
	}

	/** A SCHEDULED meet-and-greet an hour from now, by video. */
	public MeetAndGreetView scheduled(UUID providerId, UUID agreementId, Actor staff) {
		return scheduled(providerId, agreementId, staff, MeetAndGreetMode.VIDEO);
	}

	private MeetAndGreetView scheduled(UUID providerId, UUID agreementId, Actor staff, MeetAndGreetMode mode) {
		Instant start = this.clock.instant().plus(Duration.ofHours(1));
		MeetAndGreetView scheduled = MarketScope.call(ETHIOPIA, () -> this.meetAndGreets.schedule(staff,
				"test-key-" + UuidV7.next(), new MeetAndGreetView.Schedule(providerId, null, agreementId,
						mode, start, start.plus(Duration.ofMinutes(30)), null)));
		this.records.add(scheduled.id());
		return scheduled;
	}

	/** Tracks a meet-and-greet made elsewhere, for {@link #deleteAll}. */
	public void track(UUID meetAndGreetId) {
		this.records.add(meetAndGreetId);
	}

	/** The access-log entries of a record. */
	public long accesses(UUID recordId) {
		return this.jdbc.sql("select count(*) from sensitive_details_accesses where record_id = :id")
			.param("id", recordId)
			.query(Long.class)
			.single();
	}

	public void deleteAll() {
		if (!this.records.isEmpty()) {
			Map<String, Object> ids = Map.of("ids", this.records);
			this.jdbc.sql("delete from safeguarding_staff_notes where record_id in (:ids)").params(ids).update();
			this.jdbc.sql("delete from meet_and_greets where id in (:ids)").params(ids).update();
			this.records.clear();
		}
		if (!this.completions.isEmpty()) {
			this.jdbc.sql("delete from training_completions where id in (:ids)")
				.param("ids", this.completions)
				.update();
			this.completions.clear();
		}
		if (!this.signOffs.isEmpty()) {
			this.jdbc.sql("delete from training_practical_sign_offs where id in (:ids)")
				.param("ids", this.signOffs)
				.update();
			this.signOffs.clear();
		}
		if (this.createdModule != null) {
			this.jdbc.sql("delete from training_completions where module_id = :id")
				.param("id", this.createdModule)
				.update();
			this.jdbc.sql("delete from training_practical_sign_offs where module_id = :id")
				.param("id", this.createdModule)
				.update();
			this.jdbc.sql("delete from training_module_versions where module_id = :id")
				.param("id", this.createdModule)
				.update();
			this.jdbc.sql("delete from training_modules where id = :id").param("id", this.createdModule).update();
			this.createdModule = null;
		}
	}

	/** The safeguarding module of the market, created as a DRAFT (with its history) and a first version when missing. */
	private UUID module(Instant at) {
		List<UUID> found = this.jdbc.sql("select id from training_modules where market_id = :market and code = :code")
			.param("market", ETHIOPIA)
			.param("code", TRAINING_MODULE)
			.query(UUID.class)
			.list();
		if (!found.isEmpty()) {
			return found.getFirst();
		}
		UUID id = UuidV7.next();
		inTransaction(() -> {
			this.jdbc.sql("""
					insert into training_modules (id, market_id, code, status, draft_content, draft_changed,
					    created_by_staff_id, version, created_at, updated_at)
					values (:id, :market, :code, 'DRAFT', '{}', true, :staff, 0, :at, :at)""")
				.param("id", id)
				.param("market", ETHIOPIA)
				.param("code", TRAINING_MODULE)
				.param("staff", UuidV7.next())
				.param("at", Timestamp.from(at))
				.update();
			this.history.recordTransition(
					new StatusChange("training.module", id, ETHIOPIA, null, "DRAFT", "CREATE", SYSTEM, "test", null, at));
			this.jdbc.sql("""
					insert into training_module_versions (id, market_id, module_id, version_number, content,
					    published_at, published_by_staff_id, version, created_at, updated_at)
					values (:version, :market, :id, 1, '{}', :at, :staff, 0, :at, :at)""")
				.param("version", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("id", id)
				.param("staff", UuidV7.next())
				.param("at", Timestamp.from(at))
				.update();
		});
		this.createdModule = id;
		return id;
	}

	private void inTransaction(Runnable work) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> work.run()));
	}

}
