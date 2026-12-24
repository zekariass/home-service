package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionRejectedException.Reason;
import com.homeservice.api.shared.time.TestClock;

/**
 * Versioned configuration against a real database (Design §5.6), through the published
 * {@link ConfigVersions} API, plus the database's own immutability rules through plain SQL.
 * <p>
 * Versions, their status history and their audit entries are kept for good, so tests never delete
 * them (AGENTS.md section 6). Every test uses a fresh key, and the shared test clock is fixed per
 * test and released afterwards.
 */
@IntegrationTest
class ConfigVersionsIntegrationTest {

	/** The seeded Ethiopia and Uganda markets (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	/** A type that can be published directly; its content needs a name. */
	static final ConfigType POLICY = ConfigType.builder("administration.test-policy", 1)
		.validator(content -> content.tree().has("name") ? List.of() : List.of("name is required"))
		.build();

	/** A type whose every version needs maker-checker approval. */
	static final ConfigType APPROVED = ConfigType.builder("administration.test-approved", 1)
		.publishApproval(PublishApproval.REQUIRED)
		.build();

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-checker"), "admin-console");

	/** Where each test fixes the clock. Every test uses its own key, so they do not interfere. */
	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	@Autowired
	ConfigVersions versions;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	String key;

	@BeforeEach
	void freshKeyAndFixedTime() {
		this.key = "test-" + UuidV7.next();
		this.clock.fixAt(START);
	}

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	// --- Done when: a published version can't be edited ---

	@Test
	void aDraftCanBeEditedButAPublishedVersionCannot() {
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v1"),
				"first", MAKER));
		ConfigVersion edited = inEthiopia(() -> this.versions.updateDraft(POLICY, draft.id(), draft.revision(),
				content("Illustrative v1, edited"), "first, edited", MAKER));
		assertThat(edited.content()).isEqualTo(content("Illustrative v1, edited"));
		assertThat(edited.revision()).isEqualTo(draft.revision() + 1);

		ConfigVersion published = inEthiopia(() -> this.versions.publish(POLICY, draft.id(), null, MAKER));

		assertThatExceptionOfType(ConfigVersionNotEditableException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.updateDraft(POLICY, published.id(), published.revision(),
					content("Sneaky change"), null, MAKER)))
			.satisfies(ex -> assertThat(ex.status()).isEqualTo(Status.PUBLISHED));
		assertThat(inEthiopia(() -> this.versions.find(POLICY, published.id())).orElseThrow().content())
			.isEqualTo(content("Illustrative v1, edited"));
	}

	@Test
	void theDatabaseRejectsEveryChangeToAPublishedVersionExceptArchiving() {
		ConfigVersion published = publishedVersion(content("Illustrative v1"));
		ConfigContent other = content("Changed behind the API");

		assertRejected("update config_versions set content = :content, content_hash = :hash where id = :id",
				Map.of("content", other.json(), "hash", other.hash(), "id", published.id()));
		assertRejected("update config_versions set change_summary = 'rewritten' where id = :id",
				Map.of("id", published.id()));
		assertRejected("update config_versions set effective_from = effective_from + interval '1 day' where id = :id",
				Map.of("id", published.id()));
		assertRejected("update config_versions set status = 'DRAFT' where id = :id", Map.of("id", published.id()));
		assertRejected("update config_versions set version_number = 99 where id = :id", Map.of("id", published.id()));
		assertRejected("delete from config_versions where id = :id", Map.of("id", published.id()));
		// Archiving is allowed, but not together with any other change.
		assertRejected("""
				update config_versions set status = 'ARCHIVED', closed_by_type = 'STAFF', closed_by_id = 'staff-x',
				  closed_at = now(), change_summary = 'rewritten while archiving' where id = :id""",
				Map.of("id", published.id()));

		assertThat(this.jdbc.sql("select content from config_versions where id = :id")
			.param("id", published.id())
			.query(String.class)
			.single()).isEqualTo(content("Illustrative v1").json());
	}

	@Test
	void theDatabaseLetsADraftChangeButChecksItsHash() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v1"), null, MAKER));
		ConfigContent other = content("Edited in SQL");

		assertThat(this.jdbc.sql("update config_versions set content = :content, content_hash = :hash where id = :id")
			.param("content", other.json())
			.param("hash", other.hash())
			.param("id", draft.id())
			.update()).isEqualTo(1);
		assertRejected("update config_versions set content = :content where id = :id",
				Map.of("content", content("Hash not updated").json(), "id", draft.id()));
		assertRejected("delete from config_versions where id = :id", Map.of("id", draft.id()));
	}

	@Test
	void contentAwaitingApprovalIsFrozenToo() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));
		ConfigVersion pending = inEthiopia(() -> this.versions.submitForApproval(APPROVED, draft.id(), null, MAKER));
		ConfigContent other = content("Changed while pending");

		assertThatExceptionOfType(ConfigVersionNotEditableException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.updateDraft(APPROVED, pending.id(), pending.revision(), other, null, MAKER)));
		assertRejected("update config_versions set content = :content, content_hash = :hash where id = :id",
				Map.of("content", other.json(), "hash", other.hash(), "id", pending.id()));
	}

	// --- Done when: a record referencing version 3 still reads version 3 after version 4 publishes ---

	@Test
	void aRecordReferencingVersion3StillReadsVersion3AfterVersion4IsPublished() {
		publishedVersion(content("Illustrative v1"));
		publishedVersion(content("Illustrative v2"));
		ConfigVersion v3 = publishedVersion(content("Illustrative v3"));
		// What an agreement stores when it is created (Design §5.6, §15.7).
		SampleAgreement agreement = new SampleAgreement(UuidV7.next(), v3.ref(), v3.id());
		assertThat(agreement.policy().number()).isEqualTo(3);

		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion v4 = publishedVersion(content("Illustrative v4"));

		ConfigVersion byRef = inEthiopia(() -> this.versions.get(POLICY, agreement.policy()));
		ConfigVersion byId = inEthiopia(() -> this.versions.find(POLICY, agreement.policyVersionId())).orElseThrow();
		assertThat(byRef.number()).isEqualTo(3);
		assertThat(byRef.content()).isEqualTo(content("Illustrative v3"));
		assertThat(byRef.content().hash()).isEqualTo(v3.content().hash());
		assertThat(byRef).isEqualTo(v3);
		assertThat(byId).isEqualTo(v3);
		assertThat(inEthiopia(() -> this.versions.activeAt(POLICY, this.key, this.clock.instant())))
			.hasValueSatisfying(active -> assertThat(active.id()).isEqualTo(v4.id()));
	}

	@Test
	void publishAtMakesAVersionActiveFromItsEffectiveTimeAndTimesOnlyMoveForward() {
		Instant now = this.clock.instant();
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		ConfigVersion v2draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v2"), null, MAKER));
		ConfigVersion v2 = inEthiopia(
				() -> this.versions.publish(POLICY, v2draft.id(), now.plus(Duration.ofDays(1)), MAKER));

		assertThat(v2.scheduledAt(now)).isTrue();
		assertThat(activeNumberAt(now.plus(Duration.ofHours(23)))).isEqualTo(v1.number());
		assertThat(activeNumberAt(now.plus(Duration.ofDays(1)))).isEqualTo(v2.number());
		assertThat(activeNumberAt(now.minusSeconds(1))).isNull();

		ConfigVersion v3draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v3"), null, MAKER));
		assertThatExceptionOfType(ConfigVersionConflictException.class).isThrownBy(
				() -> inEthiopia(() -> this.versions.publish(POLICY, v3draft.id(), now.plus(Duration.ofHours(1)), MAKER)))
			.withMessageContaining("archive version " + v2.number() + " first");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(POLICY, v3draft.id(), now.minusSeconds(60), MAKER)));
	}

	// --- Status history and audit log record publishing and approval ---

	@Test
	void publishingIsRecordedInTheStatusHistoryAndTheAuditLog() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v1"), "first", MAKER));
		ConfigVersion published = inEthiopia(
				() -> this.versions.publish(POLICY, draft.id(), null, MAKER.because("Illustrative launch")));

		List<StatusHistoryEntry> timeline = inEthiopia(() -> this.versions.timeline(POLICY, published.id()));
		assertThat(timeline).extracting(StatusHistoryEntry::previousStatus, StatusHistoryEntry::newStatus,
				StatusHistoryEntry::event)
			.containsExactly(tuple(null, "DRAFT", "CREATE"),
					tuple("DRAFT", "PUBLISHED", "PUBLISH"));
		assertThat(timeline.get(1).actor()).isEqualTo(MAKER.actor());
		assertThat(timeline.get(1).source()).isEqualTo("admin-console");
		assertThat(timeline.get(1).reason()).isEqualTo("Illustrative launch");

		List<AuditEntry> audit = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, ConfigVersionLifecycle.RECORD_TYPE, published.id().toString()));
		assertThat(audit).extracting(AuditEntry::action).containsExactly("config.version.published");
		assertThat(audit.get(0).actor()).isEqualTo(MAKER.actor());
		assertThat(audit.get(0).details()).contains(published.content().hash())
			.contains("\"versionNumber\":1")
			.contains(this.key);
	}

	@Test
	void approvalIsMakerCheckerAndIsRecorded() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(APPROVED, draft.id(), null, MAKER)))
			.satisfies(ex -> {
				assertThat(ex.reason()).isEqualTo(Reason.GUARD_FAILED);
				assertThat(ex.guard()).isEqualTo("approval-not-required");
			});

		Instant requested = this.clock.instant().plus(Duration.ofHours(2));
		ConfigVersion pending = inEthiopia(
				() -> this.versions.submitForApproval(APPROVED, draft.id(), requested, MAKER));
		assertThat(pending.status()).isEqualTo(Status.PENDING_APPROVAL);
		assertThat(pending.submittedBy()).isEqualTo(MAKER.actor());

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(APPROVED, draft.id(), MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(APPROVED, draft.id(),
					ConfigAction.by(Actor.system("config-job"), "scheduler"))))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(Reason.ACTOR_NOT_ALLOWED));

		ConfigVersion approved = inEthiopia(() -> this.versions.approve(APPROVED, draft.id(), CHECKER));

		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		assertThat(approved.publishedBy()).isEqualTo(CHECKER.actor());
		assertThat(approved.effectiveFrom()).isEqualTo(requested);
		assertThat(inEthiopia(() -> this.versions.timeline(APPROVED, approved.id())))
			.extracting(StatusHistoryEntry::event, entry -> entry.actor().id())
			.containsExactly(tuple("CREATE", "staff-maker"),
					tuple("SUBMIT_FOR_APPROVAL", "staff-maker"),
					tuple("APPROVE", "staff-checker"));
		List<AuditEntry> audit = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, ConfigVersionLifecycle.RECORD_TYPE, approved.id().toString()));
		assertThat(audit).extracting(AuditEntry::action)
			.containsExactly("config.version.submitted", "config.version.approved");
		assertThat(audit.get(1).actor()).isEqualTo(CHECKER.actor());
		assertThat(audit.get(1).details()).contains("STAFF:staff-maker");
	}

	@Test
	void aVersionApprovedAfterItsRequestedTimeTakesEffectAtApprovalNotRetroactively() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));
		inEthiopia(() -> this.versions.submitForApproval(APPROVED, draft.id(),
				this.clock.instant().plus(Duration.ofHours(1)), MAKER));
		this.clock.advance(Duration.ofHours(3));

		ConfigVersion approved = inEthiopia(() -> this.versions.approve(APPROVED, draft.id(), CHECKER));

		assertThat(approved.effectiveFrom()).isEqualTo(this.clock.instant());
	}

	@Test
	void aRejectedVersionIsClosedWithItsReason() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));
		inEthiopia(() -> this.versions.submitForApproval(APPROVED, draft.id(), null, MAKER));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.versions.reject(APPROVED, draft.id(), CHECKER)));
		ConfigVersion rejected = inEthiopia(
				() -> this.versions.reject(APPROVED, draft.id(), CHECKER.because("Illustrative: wrong rate")));

		assertThat(rejected.status()).isEqualTo(Status.REJECTED);
		assertThat(rejected.closedReason()).isEqualTo("Illustrative: wrong rate");
		assertThat(inEthiopia(() -> this.versions.activeAt(APPROVED, this.key, this.clock.instant()))).isEmpty();
	}

	// --- Archive ---

	@Test
	void onlyAVersionThatIsNotActiveCanBeArchived() {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		Instant v1Active = this.clock.instant();
		ConfigAction archiving = MAKER.because("Illustrative clean-up");

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.archive(POLICY, v1.id(), archiving)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("not-currently-active"));

		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion v2 = publishedVersion(content("Illustrative v2"));
		this.clock.advance(Duration.ofMinutes(1));
		ConfigVersion archived = inEthiopia(() -> this.versions.archive(POLICY, v1.id(), archiving));

		assertThat(archived.status()).isEqualTo(Status.ARCHIVED);
		assertThat(archived.content()).isEqualTo(v1.content());
		assertThat(inEthiopia(() -> this.versions.get(POLICY, v1.ref())).status()).isEqualTo(Status.ARCHIVED);
		// What was in effect in the past does not change when an old version is archived later.
		assertThat(activeNumberAt(v1Active)).isEqualTo(v1.number());
		assertThat(activeNumberAt(this.clock.instant())).isEqualTo(v2.number());
	}

	@Test
	void archivingAScheduledVersionCancelsIt() {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v2"), null, MAKER));
		Instant later = this.clock.instant().plus(Duration.ofDays(7));
		ConfigVersion scheduled = inEthiopia(() -> this.versions.publish(POLICY, draft.id(), later, MAKER));

		inEthiopia(() -> this.versions.archive(POLICY, scheduled.id(), MAKER.because("Illustrative: postponed")));

		assertThat(activeNumberAt(later.plus(Duration.ofDays(1)))).isEqualTo(v1.number());
	}

	// --- History, diff and other rules ---

	@Test
	void historyListsEveryVersionAndTheDiffShowsWhatChanged() {
		ConfigVersion v1 = publishedVersion(ConfigContent.parse("{\"name\": \"Illustrative\", \"window\": \"PT24H\"}"));
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(POLICY, this.key,
				ConfigContent.parse("{\"name\": \"Illustrative\", \"window\": \"PT48H\", \"fee\": \"50.00\"}"),
				"Longer window", MAKER));
		ConfigVersion discardedLater = inEthiopia(() -> this.versions.discard(POLICY, draft.id(), MAKER));

		List<ConfigVersion> history = inEthiopia(() -> this.versions.history(POLICY, this.key));

		assertThat(history).extracting(ConfigVersion::number, ConfigVersion::status)
			.containsExactly(tuple(1, Status.PUBLISHED),
					tuple(2, Status.DISCARDED));
		assertThat(history.get(1).basedOnNumber()).isEqualTo(1);
		assertThat(history.get(1).changeSummary()).isEqualTo("Longer window");
		assertThat(inEthiopia(() -> this.versions.diff(POLICY, v1.id(), discardedLater.id())).describe())
			.isEqualTo("""
					+ /fee: "50.00"
					~ /window: "PT24H" -> "PT48H"
					""");
		// Discarded numbers are not reused.
		assertThat(publishedVersion(content("Illustrative v3")).number()).isEqualTo(3);
	}

	@Test
	void aKeyHasOneOpenVersionAndStaleEditsAreRefused() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v1"), null, MAKER));

		assertThatExceptionOfType(ConfigVersionConflictException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Second draft"), null, CHECKER)));

		inEthiopia(() -> this.versions.updateDraft(POLICY, draft.id(), draft.revision(), content("Edit A"), null,
				MAKER));
		assertThatExceptionOfType(ConfigVersionConflictException.class).isThrownBy(() -> inEthiopia(() -> this.versions
			.updateDraft(POLICY, draft.id(), draft.revision(), content("Edit B, stale"), null, CHECKER)));
	}

	@Test
	void contentIsCheckedByItsTypesValidator() {
		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(
					() -> this.versions.createDraft(POLICY, this.key, ConfigContent.parse("{\"window\": 1}"), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("name is required"));
	}

	@Test
	void versionsAreScopedToTheirMarketAndType() {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));

		assertThat(MarketScope.call(UGANDA, () -> this.versions.find(POLICY, v1.id()))).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> this.versions.history(POLICY, this.key))).isEmpty();
		assertThat(inEthiopia(() -> this.versions.find(APPROVED, v1.id()))).isEmpty();
		assertThatExceptionOfType(ConfigVersionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.get(APPROVED, v1.ref())));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.versions.find(POLICY, v1.id()));
	}

	private ConfigVersion publishedVersion(ConfigContent content) {
		return inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(POLICY, this.key, content, null, MAKER);
			return this.versions.publish(POLICY, draft.id(), null, MAKER);
		});
	}

	private Integer activeNumberAt(Instant at) {
		return inEthiopia(() -> this.versions.activeAt(POLICY, this.key, at)).map(ConfigVersion::number).orElse(null);
	}

	private void assertRejected(String sql, Map<String, ?> params) {
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql(sql).params(params).update());
	}

	private static ConfigContent content(String name) {
		return ConfigContent.parse("{\"name\": \"" + name + "\"}");
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	/** Stands in for a module's record that used a configuration version. */
	record SampleAgreement(UUID id, ConfigVersionRef policy, UUID policyVersionId) {

	}

}
