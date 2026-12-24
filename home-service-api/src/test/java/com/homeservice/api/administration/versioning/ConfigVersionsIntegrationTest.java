package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistoryEntry;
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
 * {@link ConfigVersions} API. The database's own rules are tested through plain SQL in
 * {@code ConfigVersionsDatabaseIntegrationTest}.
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

	static final ConfigType POLICY = TestConfigTypes.POLICY;

	static final ConfigType APPROVED = TestConfigTypes.APPROVED;

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-checker"), "admin-console");

	/** Where each test fixes the clock. Every test uses its own key, so they do not interfere. */
	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	@Autowired
	ConfigVersions versions;

	@Autowired
	AuditLog auditLog;

	@Autowired
	ConfigPromotion promotion;

	@Autowired
	ConfigVersionEventRecorder events;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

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
	void contentAwaitingApprovalIsFrozenToo() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));
		ConfigVersion pending = inEthiopia(() -> this.versions.submitForApproval(APPROVED, draft.id(), null, MAKER));
		ConfigContent other = content("Changed while pending");

		assertThatExceptionOfType(ConfigVersionNotEditableException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.updateDraft(APPROVED, pending.id(), pending.revision(), other, null, MAKER)));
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
		Instant beforeV2 = now.plus(Duration.ofHours(1));
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(POLICY, v3draft.id(), beforeV2, MAKER)))
			.withMessageContaining("archive version " + v2.number() + " first");
		Instant past = now.minusSeconds(60);
		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(POLICY, v3draft.id(), past, MAKER)));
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

		List<AuditEntry> audit = inEthiopia(() -> this.auditLog.entriesFor(ETHIOPIA,
				ConfigVersionLifecycle.RECORD_TYPE, published.id().toString()));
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
			.isThrownBy(() -> inEthiopia(() -> this.versions.createDraft(POLICY, this.key,
					ConfigContent.parse("{\"window\": 1}"), null, MAKER)))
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

	// --- Maker-checker covers every editor ---

	@Test
	void nobodyWhoEditedADraftCanApproveIt() {
		ConfigAction other = ConfigAction.by(Actor.staff("staff-third"), "admin-console");
		// A creates, B changes the rate, A edits trivially and submits: B must not approve.
		ConfigVersion created = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, rate("100.00"), null, MAKER));
		ConfigVersion byB = inEthiopia(() -> this.versions.updateDraft(APPROVED, created.id(), created.revision(),
				rate("150.00"), null, CHECKER));
		ConfigVersion byA = inEthiopia(() -> this.versions.updateDraft(APPROVED, created.id(), byB.revision(),
				rate("150.00"), "typo fixed", MAKER));
		inEthiopia(() -> this.versions.submitForApproval(APPROVED, byA.id(), null, MAKER));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(APPROVED, created.id(), CHECKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
		assertThat(inEthiopia(() -> this.versions.makers(APPROVED, created.id())))
			.containsExactlyInAnyOrder(MAKER.actor(), CHECKER.actor());

		ConfigVersion approved = inEthiopia(() -> this.versions.approve(APPROVED, created.id(), other));
		assertThat(approved.publishedBy()).isEqualTo(other.actor());
	}

	// --- Only the registered type counts ---

	@Test
	void aTypeBuiltAdHocWithARegisteredNameCannotSkipApprovalOrValidation() {
		ConfigType lenientCopy = ConfigType.builder(APPROVED.name(), 1).build();
		ConfigType unvalidatedCopy = ConfigType.builder(POLICY.name(), 1).build();
		ConfigType unregistered = ConfigType.builder("administration.test-unregistered", 1).build();

		assertThatExceptionOfType(UnknownConfigTypeException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.createDraft(lenientCopy, this.key, content("Illustrative"), null, MAKER)));
		assertThatExceptionOfType(UnknownConfigTypeException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.createDraft(unvalidatedCopy, this.key, ConfigContent.parse("{}"), null, MAKER)));
		assertThatExceptionOfType(UnknownConfigTypeException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.createDraft(unregistered, this.key, content("Illustrative"), null, MAKER)));
	}

	@Test
	void aVersionRemembersThatItsTypeRequiredApproval() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));

		assertThat(draft.approvalRequired()).isTrue();
		assertThat(inEthiopia(() -> this.versions.createDraft(POLICY, this.key, content("Illustrative"), null, MAKER))
			.approvalRequired()).isFalse();
	}

	@Test
	void onlyStaffOrTheSystemCreateAndEditDrafts() {
		ConfigAction customer = ConfigAction.by(Actor.customer("customer-1"), "customer-app");

		assertThatIllegalArgumentException().isThrownBy(() -> inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative"), null, customer)));
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(POLICY, this.key, content("Illustrative"),
				null, ConfigAction.by(Actor.system("config-seed"), "seed")));
		assertThatIllegalArgumentException().isThrownBy(() -> inEthiopia(() -> this.versions.updateDraft(POLICY,
				draft.id(), draft.revision(), content("Changed"), null, customer)));
	}

	// --- Events ---

	@Test
	void publishingAndApprovingPublishTheVersionPublishedEvent() {
		ConfigVersion published = publishedVersion(content("Illustrative v1"));
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));
		inEthiopia(() -> this.versions.submitForApproval(APPROVED, draft.id(), null, MAKER));
		ConfigVersion approved = inEthiopia(() -> this.versions.approve(APPROVED, draft.id(), CHECKER));

		assertThat(this.events.publishedFor(published.id())).singleElement().satisfies(event -> {
			assertThat(event.marketId()).isEqualTo(ETHIOPIA);
			assertThat(event.ref()).isEqualTo(published.ref());
			assertThat(event.effectiveFrom()).isEqualTo(published.effectiveFrom());
		});
		assertThat(this.events.publishedFor(approved.id())).singleElement()
			.satisfies(event -> assertThat(event.type()).isEqualTo(APPROVED.name()));
		assertThat(this.events.publishedFor(draft.id())).hasSize(1);
	}

	@Test
	void aRefusedPublicationPublishesNoEvent() {
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(APPROVED, this.key, content("Illustrative v1"), null, MAKER));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(APPROVED, draft.id(), null, MAKER)));
		assertThat(this.events.publishedFor(draft.id())).isEmpty();
	}

	@Test
	void archivingPublishesTheVersionArchivedEventAndSaysWhetherItCancelledAScheduledVersion() {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		this.clock.advance(Duration.ofMinutes(1));
		publishedVersion(content("Illustrative v2"));
		ConfigVersion v3draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v3"), null, MAKER));
		Instant later = this.clock.instant().plus(Duration.ofDays(7));
		ConfigVersion scheduled = inEthiopia(() -> this.versions.publish(POLICY, v3draft.id(), later, MAKER));
		ConfigAction archiving = MAKER.because("Illustrative clean-up");

		inEthiopia(() -> this.versions.archive(POLICY, v1.id(), archiving));
		inEthiopia(() -> this.versions.archive(POLICY, scheduled.id(), archiving));

		assertThat(this.events.archivedFor(v1.id())).singleElement().satisfies(event -> {
			assertThat(event.marketId()).isEqualTo(ETHIOPIA);
			assertThat(event.ref()).isEqualTo(v1.ref());
			assertThat(event.archivedAt()).isEqualTo(this.clock.instant());
			assertThat(event.cancelled()).isFalse();
		});
		assertThat(this.events.archivedFor(scheduled.id())).singleElement().satisfies(event -> {
			assertThat(event.effectiveFrom()).isEqualTo(later);
			assertThat(event.cancelled()).isTrue();
		});
	}

	@Test
	void aRefusedArchivePublishesNoEvent() {
		ConfigVersion active = publishedVersion(content("Illustrative v1"));

		assertThatExceptionOfType(TransitionRejectedException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.archive(POLICY, active.id(), MAKER.because("Illustrative clean-up"))));
		assertThat(this.events.archivedFor(active.id())).isEmpty();
	}

	// --- Content that skipped ConfigContent's rules is refused ---

	@Test
	void contentThatIsNotCanonicalCannotBeWrittenOrImported() {
		// ofStored and a hand-built bundle skip every content rule.
		ConfigContent unsorted = ConfigContent.ofStored("{\"rate\":\"1.00\",\"name\":\"Illustrative\"}");
		ConfigContent duplicate = ConfigContent.ofStored("{\"name\":\"Illustrative\",\"name\":\"Other\"}");
		ConfigContent huge = ConfigContent.ofStored("{\"name\":\"Illustrative\",\"rate\":1e999999}");

		for (ConfigContent content : List.of(unsorted, duplicate, huge)) {
			assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(
					() -> inEthiopia(() -> this.versions.createDraft(POLICY, this.key, content, null, MAKER)));
		}
		ConfigVersion draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative"), null, MAKER));
		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> inEthiopia(
				() -> this.versions.updateDraft(POLICY, draft.id(), draft.revision(), unsorted, null, MAKER)));
		ConfigVersion published = inEthiopia(() -> this.versions.publish(POLICY, draft.id(), null, MAKER));
		ConfigBundle exported = inEthiopia(() -> this.promotion.export(POLICY, published.id()));
		ConfigBundle handBuilt = new ConfigBundle(exported.sourceEnvironment(), exported.exportedAt(),
				exported.marketId(), exported.type(), exported.key(), UuidV7.next(), 7, exported.schemaVersion(),
				exported.sourceEffectiveFrom(), null, exported.sourceMakers(), unsorted);
		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(
				() -> inEthiopia(() -> this.promotion.importForApproval(POLICY, handBuilt, null, CHECKER)));
		assertThat(inEthiopia(() -> this.versions.history(POLICY, this.key))).hasSize(1);
	}

	// --- Import replays ---

	@Test
	void aBundleWhoseContentIsAlreadyScheduledHereIsRefused() {
		publishedVersion(content("Illustrative v1"));
		ConfigVersion v2draft = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v2"), null, MAKER));
		ConfigVersion scheduled = inEthiopia(() -> this.versions.publish(POLICY, v2draft.id(),
				this.clock.instant().plus(Duration.ofDays(7)), MAKER));
		ConfigBundle exported = inEthiopia(() -> this.promotion.export(POLICY, scheduled.id()));
		// The same content, as another environment would export it.
		ConfigBundle fromElsewhere = new ConfigBundle("staging", exported.exportedAt(), exported.marketId(),
				exported.type(), exported.key(), UuidV7.next(), 2, exported.schemaVersion(),
				exported.sourceEffectiveFrom(), null, exported.sourceMakers(), exported.content());

		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.promotion.importForApproval(POLICY, fromElsewhere, null, CHECKER)))
			.withMessageContaining("already has this content published here (version 2");
	}

	// --- Concurrency on one key ---

	/**
	 * The service takes the key's advisory lock before it reads: while another transaction holds
	 * it, a draft for the key waits. Without the lock the draft would be created at once.
	 */
	@Test
	void aWriteToAKeyWaitsForTheKeysAdvisoryLock() throws Exception {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = executor.submit(() -> transaction.executeWithoutResult(status -> {
				// The same lock as ConfigVersionRepository.lockKey.
				this.jdbc.sql("select pg_advisory_xact_lock(:lockClass, hashtext(:lockKey))")
					.param("lockClass", 0x434E4656)
					.param("lockKey", ETHIOPIA + "|" + POLICY.name() + "|" + this.key)
					.query((rs, rowNum) -> 1)
					.single();
				locked.countDown();
				awaitQuietly(release);
			}));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
			Future<ConfigVersion> draft = executor.submit(() -> inEthiopia(
					() -> this.versions.createDraft(POLICY, this.key, content("Illustrative"), null, MAKER)));

			assertThatExceptionOfType(TimeoutException.class)
				.isThrownBy(() -> draft.get(500, TimeUnit.MILLISECONDS));
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
			assertThat(draft.get(30, TimeUnit.SECONDS).number()).isEqualTo(1);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	// Smoke tests: the outcome of two writes to one key at the same time. The unique indexes alone
	// would also give these outcomes, so they check the result and the error type under
	// concurrency (no deadlock, no second open version), not the advisory lock; the test above
	// checks the lock.

	@Test
	void ofTwoConcurrentDraftsForOneKeyExactlyOneIsCreated() throws Exception {
		List<Outcome> outcomes = concurrently(
				() -> this.versions.createDraft(POLICY, this.key, content("Draft A"), null, MAKER),
				() -> this.versions.createDraft(POLICY, this.key, content("Draft B"), null, CHECKER));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
			.singleElement()
			.satisfies(outcome -> assertThat(outcome.failure()).isInstanceOf(ConfigVersionConflictException.class));
		assertThat(inEthiopia(() -> this.versions.history(POLICY, this.key))).hasSize(1);
	}

	@Test
	void aConcurrentDraftAndImportForOneKeyCannotBothOpenAVersion() throws Exception {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		ConfigBundle bundle = inEthiopia(() -> this.promotion.export(POLICY, v1.id()));
		this.clock.advance(Duration.ofMinutes(1));
		publishedVersion(content("Illustrative v2"));

		List<Outcome> outcomes = concurrently(
				() -> this.versions.createDraft(POLICY, this.key, content("Draft"), null, MAKER),
				() -> this.promotion.importForApproval(POLICY, bundle, null, CHECKER));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
			.singleElement()
			.satisfies(outcome -> assertThat(outcome.failure()).isInstanceOf(ConfigVersionConflictException.class));
		assertThat(inEthiopia(() -> this.versions.history(POLICY, this.key)))
			.filteredOn(version -> version.status() == Status.DRAFT || version.status() == Status.PENDING_APPROVAL)
			.hasSize(1);
	}

	@Test
	void aConcurrentPublishAndArchiveNeverLeaveTheKeyWithoutAnActiveVersion() throws Exception {
		ConfigVersion v1 = publishedVersion(content("Illustrative v1"));
		ConfigVersion v2 = inEthiopia(
				() -> this.versions.createDraft(POLICY, this.key, content("Illustrative v2"), null, MAKER));

		List<Outcome> outcomes = concurrently(() -> this.versions.publish(POLICY, v2.id(), null, MAKER),
				() -> this.versions.archive(POLICY, v1.id(), CHECKER.because("Illustrative clean-up")));

		assertThat(outcomes.get(0).succeeded()).isTrue();
		Outcome archive = outcomes.get(1);
		if (!archive.succeeded()) {
			// The archive ran first, while version 1 was still the active one.
			assertThat(archive.failure()).isInstanceOfSatisfying(TransitionRejectedException.class,
					ex -> assertThat(ex.guard()).isEqualTo("not-currently-active"));
		}
		assertThat(activeNumberAt(this.clock.instant())).isEqualTo(v2.number());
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

	/** Runs both operations in Ethiopia at the same time, on two threads. */
	private List<Outcome> concurrently(Supplier<?> first, Supplier<?> second) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Outcome>> futures = new ArrayList<>();
			for (Supplier<?> operation : List.of(first, second)) {
				futures.add(executor.submit(() -> {
					start.await();
					try {
						inEthiopia(operation);
						return new Outcome(null);
					}
					catch (RuntimeException ex) {
						return new Outcome(ex);
					}
				}));
			}
			start.countDown();
			List<Outcome> outcomes = new ArrayList<>();
			for (Future<Outcome> future : futures) {
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			}
			return outcomes;
		}
		finally {
			executor.shutdownNow();
		}
	}

	record Outcome(@Nullable RuntimeException failure) {

		boolean succeeded() {
			return this.failure == null;
		}

	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Not released in time");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static ConfigContent rate(String amount) {
		return ConfigContent.parse("{\"name\": \"Illustrative rate\", \"rate\": \"" + amount + "\"}");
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
