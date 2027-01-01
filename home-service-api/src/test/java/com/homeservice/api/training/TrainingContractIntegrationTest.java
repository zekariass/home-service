package com.homeservice.api.training;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.training.TrainingFixtures.Provider;

/**
 * The training endpoints answer exactly as {@code contracts/openapi/modules/training.yaml} says:
 * the documented status, media type and headers, and a body that matches the documented schema
 * (no missing and no undocumented fields), for staff with and without the permissions and for the
 * provider app. Provider responses never carry an answer key. Every documented example of an
 * implemented operation matches its schema too. All names and texts are fake.
 */
@IntegrationTest
class TrainingContractIntegrationTest {

	static final String MODULES = "/api/v1/admin/training/modules";

	static final String MODULE = MODULES + "/{moduleId}";

	static final String MY = "/api/v1/provider/training";

	static final String MY_MODULE = MY + "/modules/{moduleId}";

	static final String MY_ATTEMPT = MY + "/quiz-attempts/{attemptId}";

	static final String[] STAFF_PERMISSIONS = { "training.view-modules", "training.manage-modules",
			"training.publish-modules", "training.view-records", "training.manage-certifications",
			"training.manage-certification-paths", "training.record-sign-offs" };

	static final String PATHS = "/api/v1/admin/training/certification-paths";

	static final String AWARDS = "/api/v1/admin/training/certification-awards";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	TrainingFixtures fixtures;

	IdentityTestData identity;

	IdentityApi api;

	String admin;

	String viewer;

	String other;

	@BeforeEach
	void setUp() {
		this.clock.useSystemTime();
		this.fixtures = new TrainingFixtures(this.context);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		Instant now = this.clock.instant();
		this.admin = this.identity
			.staffToken(this.identity.staffUser("training-admin", List.of("ET"), STAFF_PERMISSIONS), now);
		this.viewer = this.identity
			.staffToken(this.identity.staffUser("training-viewer", List.of("ET"), "training.view-modules"), now);
		this.other = this.identity
			.staffToken(this.identity.staffUser("training-other", List.of("ET"), "billing.view-invoices"), now);
		this.api = new IdentityApi(this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void theModuleLibraryMatchesTheContract() {
		String code = TrainingFixtures.uniqueCode("test-contract");
		Map<String, Object> input = Map.of("code", code, "names", TrainingFixtures.texts("Test module"),
				"categoryCodes", List.of(TrainingFixtures.CATEGORY), "practicalSignOffRequired", false);

		call(HttpMethod.GET, MODULES, MODULES, null, this.admin, 200);
		call(HttpMethod.GET, MODULES, MODULES, null, null, this.admin, 400);
		call(HttpMethod.GET, MODULES, MODULES, null, this.other, 403);
		call(HttpMethod.GET, MODULES, MODULES, null, null, 401);
		call(HttpMethod.POST, MODULES, MODULES, input, this.viewer, 403);
		Map<String, Object> created = call(HttpMethod.POST, MODULES, MODULES, input, this.admin, 201).json();
		String id = (String) created.get("id");
		Map<String, Object> taken = call(HttpMethod.POST, MODULES, MODULES, input, this.admin, 409).json();
		assertThat(taken.get("type")).isEqualTo("urn:home-service:problem:training-module-code-taken");
		assertThat(taken.get("moduleId")).isEqualTo(id);
		Map<String, Object> unknown = new LinkedHashMap<>(input);
		unknown.put("code", TrainingFixtures.uniqueCode("test-contract"));
		unknown.put("categoryCodes", List.of("no-such-category"));
		call(HttpMethod.POST, MODULES, MODULES, unknown, this.admin, 422);
		Map<String, Object> badCode = new LinkedHashMap<>(input);
		badCode.put("code", "Not A Code");
		call(HttpMethod.POST, MODULES, MODULES, badCode, this.admin, 400);

		String module = MODULES + "/" + id;
		call(HttpMethod.GET, MODULE, module, null, this.viewer, 200);
		call(HttpMethod.GET, MODULE, MODULES + "/" + UuidV7.next(), null, this.admin, 404);
		call(HttpMethod.GET, MODULE, module, null, "UG", this.admin, 403);
		call(HttpMethod.POST, MODULE + "/publication", module + "/publication",
				Map.of("lockVersion", created.get("lockVersion")), this.admin,
				422);
		Map<String, Object> drafted = call(HttpMethod.PUT, MODULE + "/draft", module + "/draft",
				Map.of("lockVersion", created.get("lockVersion"), "content", TrainingFixtures.content(true, false)),
				this.admin, 200)
			.json();
		call(HttpMethod.PUT, MODULE + "/draft", module + "/draft",
				Map.of("lockVersion", created.get("lockVersion"), "content", TrainingFixtures.content(true, false)),
				this.admin, 409);
		call(HttpMethod.PUT, MODULE + "/draft", module + "/draft",
				Map.of("lockVersion", drafted.get("lockVersion"), "content", TrainingFixtures.content(true, false)),
				this.viewer, 403);
		call(HttpMethod.POST, MODULE + "/publication", module + "/publication",
				Map.of("lockVersion", drafted.get("lockVersion")), this.viewer, 403);
		Map<String, Object> published = call(HttpMethod.POST, MODULE + "/publication", module + "/publication",
				Map.of("lockVersion", drafted.get("lockVersion"), "note", "Test note"), this.admin, 200)
			.json();
		assertThat(published.get("status")).isEqualTo("PUBLISHED");
		assertThat(published.get("currentVersion")).isEqualTo(1);

		String version = MODULE + "/versions/{version}";
		Map<String, Object> one = call(HttpMethod.GET, version, module + "/versions/1", null, this.viewer, 200).json();
		assertThat(one.get("passMarkPercent")).isEqualTo(80);
		assertThat(one.toString()).contains("correct=true");
		call(HttpMethod.GET, version, module + "/versions/2", null, this.viewer, 404);
		call(HttpMethod.GET, MODULES, MODULES + "?status=PUBLISHED&status=DRAFT&limit=1", null, this.viewer, 200);
		call(HttpMethod.GET, MODULES, MODULES + "?limit=0", null, this.viewer, 400);
		call(HttpMethod.GET, MODULES, MODULES + "?cursor=not-a-cursor", null, this.viewer, 400);

		call(HttpMethod.POST, MODULE + "/retirement", module + "/retirement",
				Map.of("lockVersion", published.get("lockVersion"), "reason", "Test reason"), this.viewer, 403);
		Map<String, Object> retired = call(HttpMethod.POST, MODULE + "/retirement", module + "/retirement",
				Map.of("lockVersion", published.get("lockVersion"), "reason", "Test reason"), this.admin, 200)
			.json();
		assertThat(retired.get("status")).isEqualTo("RETIRED");
		call(HttpMethod.POST, MODULE + "/retirement", module + "/retirement",
				Map.of("lockVersion", retired.get("lockVersion"), "reason", "Test reason"), this.admin, 409);
		call(HttpMethod.POST, MODULE + "/retirement", module + "/retirement", Map.of("lockVersion", 0), this.admin,
				400);
	}

	@Test
	void theSettingsMatchTheContract() {
		String settings = "/api/v1/admin/training/settings";

		Map<String, Object> seeded = call(HttpMethod.GET, settings, settings, null, this.admin, 200).json();

		assertThat(seeded.get("illustrative")).isEqualTo(true);
		// Q3 as the owner decided, seeded per market: 3 retakes, then a 24-hour wait.
		assertThat(seeded).containsEntry("quizRetakeLimit", 3).containsEntry("quizRetakeWaitHours", 24);
		// Q14 as the owner decided: a 90-day grace period to take a new required module.
		assertThat(seeded).containsEntry("certificationGraceDays", 90)
			.containsEntry("certificationLanguages", List.of("am", "en"));
		call(HttpMethod.GET, settings, settings, null, this.viewer, 403);
		call(HttpMethod.GET, settings, settings, null, null, this.admin, 400);
	}

	@Test
	void theProviderAppMatchesTheContract() {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider record = this.fixtures.provider();
		String provider = accountToken(TrainingFixtures.fakePhoneNumber(), "PROVIDER");
		String customer = accountToken(TrainingFixtures.fakePhoneNumber(), "CUSTOMER");
		String path = MY + "/modules/" + module.id();

		// Before the account is linked to a record, there is none.
		call(HttpMethod.GET, MY + "/modules", MY + "/modules", null, provider, 404);
		call(HttpMethod.GET, MY + "/modules", MY + "/modules", null, customer, 403);
		call(HttpMethod.GET, MY + "/modules", MY + "/modules", null, this.admin, 403);
		call(HttpMethod.GET, MY + "/modules", MY + "/modules", null, null, 401);
		this.fixtures.link(record.id(), UUID.fromString((String) this.api.me(provider).json().get("id")));

		IdentityApi.Answer list = call(HttpMethod.GET, MY + "/modules", MY + "/modules", null, provider, 200);
		assertThat(list.body()).contains(module.id().toString()).doesNotContain("\"correct\"");
		IdentityApi.Answer shown = call(HttpMethod.GET, MY_MODULE, path + "?language=am", null, provider, 200);
		assertThat(shown.body()).contains("\"q-2\"").doesNotContain("\"correct\"");
		call(HttpMethod.GET, MY_MODULE, path + "?language=om", null, provider, 422);
		call(HttpMethod.GET, MY_MODULE, path + "?language=Not", null, provider, 400);
		call(HttpMethod.GET, MY_MODULE, MY + "/modules/" + UuidV7.next(), null, provider, 404);
		call(HttpMethod.GET, MY_MODULE, path, null, "UG", provider, 403);

		IdentityApi.Answer pack = call(HttpMethod.POST, MY_MODULE + "/downloads", path + "/downloads",
				Map.of("version", 1, "language", "en"), provider, 200);
		assertThat(pack.headers().getCacheControl()).isEqualTo("no-store");
		assertThat(pack.body()).doesNotContain("\"correct\"");
		call(HttpMethod.POST, MY_MODULE + "/downloads", path + "/downloads", Map.of("version", 2, "language", "en"),
				provider, 409);
		call(HttpMethod.POST, MY_MODULE + "/downloads", path + "/downloads", Map.of("version", 1, "language", "om"),
				provider, 422);

		call(HttpMethod.POST, MY_MODULE + "/lesson-views", path + "/lesson-views",
				Map.of("version", 1, "lessons", List.of(Map.of("lessonId", "lesson-1"))), provider, 200);
		call(HttpMethod.POST, MY_MODULE + "/lesson-views", path + "/lesson-views",
				Map.of("version", 1, "lessons", List.of(Map.of("lessonId", "lesson-9"))), provider, 422);
		call(HttpMethod.POST, MY_MODULE + "/lesson-views", path + "/lesson-views",
				Map.of("version", 1, "lessons", List.of()), provider, 400);

		String attempts = MY_MODULE + "/quiz-attempts";
		String key = UuidV7.next().toString();
		call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1), provider, 400);
		call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1), provider,
				Map.of("Idempotency-Key", "short"), 400);
		Map<String, Object> issued = call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1),
				provider, Map.of("Idempotency-Key", key), 201)
			.json();
		assertThat(call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1), provider,
				Map.of("Idempotency-Key", key), 201)
			.json()).isEqualTo(issued);
		Map<String, Object> open = call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1),
				provider, Map.of("Idempotency-Key", UuidV7.next().toString()), 409)
			.json();
		assertThat(open.get("type")).isEqualTo("urn:home-service:problem:quiz-attempt-open");
		assertThat(open.get("openAttemptId")).isEqualTo(issued.get("attemptId"));
		call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 2), provider,
				Map.of("Idempotency-Key", key), 422);

		String attempt = MY + "/quiz-attempts/" + issued.get("attemptId");
		call(HttpMethod.GET, MY_ATTEMPT, attempt, null, provider, 200);
		call(HttpMethod.GET, MY_ATTEMPT, MY + "/quiz-attempts/" + UuidV7.next(), null, provider, 404);
		call(HttpMethod.PUT, MY_ATTEMPT + "/submission", attempt + "/submission",
				Map.of("language", "en", "answers", List.of(Map.of("questionId", "q-1", "optionIds", List.of("a")))),
				provider, 422);
		call(HttpMethod.PUT, MY_ATTEMPT + "/submission", attempt + "/submission",
				Map.of("language", "en", "answers",
						List.of(Map.of("questionId", "q-1", "optionIds", List.of("a", "a")),
								Map.of("questionId", "q-2", "optionIds", List.of("a")))),
				provider, 400);
		Map<String, Object> answers = Map.of("language", "en", "takenOffline", true, "completedAt",
				this.clock.instant().toString(), "answers",
				List.of(Map.of("questionId", "q-1", "optionIds", List.of("a")),
						Map.of("questionId", "q-2", "optionIds", List.of("c", "a"))));
		Map<String, Object> graded = call(HttpMethod.PUT, MY_ATTEMPT + "/submission", attempt + "/submission", answers,
				provider, 200)
			.json();
		assertThat(graded.get("status")).isEqualTo("SUBMITTED");
		assertThat(graded.toString()).contains("outcome=PASSED").doesNotContain("correctCount");
		assertThat(call(HttpMethod.PUT, MY_ATTEMPT + "/submission", attempt + "/submission", answers, provider, 200)
			.json()).isEqualTo(graded);
		Map<String, Object> other = call(HttpMethod.PUT, MY_ATTEMPT + "/submission", attempt + "/submission",
				Map.of("language", "en", "answers", List.of(Map.of("questionId", "q-1", "optionIds", List.of("b")),
						Map.of("questionId", "q-2", "optionIds", List.of("a", "c")))),
				provider, 409)
			.json();
		assertThat(other.get("type")).isEqualTo("urn:home-service:problem:quiz-attempt-already-submitted");
		Map<String, Object> passed = call(HttpMethod.POST, attempts, path + "/quiz-attempts", Map.of("version", 1),
				provider, Map.of("Idempotency-Key", UuidV7.next().toString()), 409)
			.json();
		assertThat(passed.get("type")).isEqualTo(TrainingStateConflictException.TYPE);
		Map<String, Object> completed = call(HttpMethod.GET, MY_MODULE, path, null, provider, 200).json();
		assertThat(completed.toString()).contains("status=COMPLETED");
	}

	@Test
	void theCertificationOperationsMatchTheContract() {
		String records = this.identity.staffToken(
				this.identity.staffUser("training-records", List.of("ET"), "training.view-records"), this.clock.instant());
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		String path = PATHS + "/" + TrainingFixtures.SKILL;
		String pathTemplate = PATHS + "/{skillCode}";

		Map<String, Object> listed = call(HttpMethod.GET, PATHS, PATHS, null, records, 200).json();
		assertThat(listed.toString()).contains("skillCode=" + TrainingFixtures.SKILL, "pathVersion=0");
		call(HttpMethod.GET, PATHS, PATHS, null, null, records, 400);
		call(HttpMethod.GET, PATHS, PATHS, null, this.viewer, 403);
		call(HttpMethod.GET, PATHS, PATHS, null, null, 401);

		Map<String, Object> input = Map.of("lockVersion", 0, "note", "Test note", "levels",
				List.of(Map.of("levelCode", "level-1", "requiredModuleIds", List.of(first.id()), "validForMonths", 12),
						Map.of("levelCode", "level-2", "requiredModuleIds", List.of(second.id()))));
		call(HttpMethod.PUT, pathTemplate, path, input, records, 403);
		call(HttpMethod.PUT, pathTemplate, PATHS + "/no-such-skill", input, this.admin, 404);
		call(HttpMethod.PUT, pathTemplate, path, Map.of("lockVersion", 0, "levels",
				List.of(Map.of("levelCode", "level-9", "requiredModuleIds", List.of(first.id())))), this.admin, 422);
		call(HttpMethod.PUT, pathTemplate, path, Map.of("lockVersion", 0, "levels",
				List.of(Map.of("levelCode", "level-1", "requiredModuleIds", List.of(first.id(), first.id())))),
				this.admin, 400);
		call(HttpMethod.PUT, pathTemplate, path, Map.of("lockVersion", 0, "levels",
				List.of(Map.of("levelCode", "level-1", "requiredModuleIds", List.of(), "validForMonths", 0))),
				this.admin, 400);
		call(HttpMethod.PUT, pathTemplate, path, Map.of("lockVersion", 0, "levels",
				List.of(Map.of("levelCode", "level-1", "requiredModuleIds", List.of()),
						Map.of("levelCode", "level-1", "requiredModuleIds", List.of()))),
				this.admin, 400);
		// Q1: the change is proposed, and a second approver applies it.
		Map<String, Object> proposed = call(HttpMethod.PUT, pathTemplate, path, input, this.admin, 202).json();
		assertThat(proposed.get("status")).isEqualTo("PENDING_APPROVAL");
		call(HttpMethod.PUT, pathTemplate, path, input, this.admin, 409);
		String changes = "/api/v1/admin/training/certification-path-changes";
		Map<String, Object> pending = call(HttpMethod.GET, changes, changes, null, records, 200).json();
		assertThat(pending.toString()).contains("id=" + proposed.get("id"));
		call(HttpMethod.GET, changes, changes, null, this.viewer, 403);
		call(HttpMethod.GET, changes, changes, null, null, records, 400);
		String approval = changes + "/{changeId}/approval";
		String approve = changes + "/" + proposed.get("id") + "/approval";
		call(HttpMethod.POST, approval, approve, null, records, 403);
		call(HttpMethod.POST, approval, changes + "/" + UuidV7.next() + "/approval", null, this.admin, 404);
		call(HttpMethod.POST, approval, approve, null, this.admin, 403);
		String checker = this.identity.staffToken(
				this.identity.staffUser("training-checker", List.of("ET"), STAFF_PERMISSIONS), this.clock.instant());
		Map<String, Object> replaced = call(HttpMethod.POST, approval, approve, null, checker, 200).json();
		assertThat(replaced.get("pathVersion")).isEqualTo(1);
		assertThat(replaced.get("illustrative")).isEqualTo(false);
		call(HttpMethod.POST, approval, approve, null, checker, 409);
		call(HttpMethod.PUT, pathTemplate, path, input, this.admin, 409);

		String rejection = changes + "/{changeId}/rejection";
		Map<String, Object> nextInput = new LinkedHashMap<>(input);
		nextInput.put("lockVersion", replaced.get("lockVersion"));
		Map<String, Object> nextChange = call(HttpMethod.PUT, pathTemplate, path, nextInput, this.admin, 202).json();
		String reject = changes + "/" + nextChange.get("id") + "/rejection";
		call(HttpMethod.POST, rejection, reject, Map.of(), checker, 400);
		call(HttpMethod.POST, rejection, reject, Map.of("reason", "Test reason"), records, 403);
		call(HttpMethod.POST, rejection, changes + "/" + UuidV7.next() + "/rejection", Map.of("reason", "Test reason"),
				checker, 404);
		Map<String, Object> rejected = call(HttpMethod.POST, rejection, reject, Map.of("reason", "Test reason"),
				checker, 200)
			.json();
		assertThat(rejected.get("status")).isEqualTo("REJECTED");
		call(HttpMethod.POST, rejection, reject, Map.of("reason", "Test reason"), checker, 409);

		Provider record = this.fixtures.provider();
		String provider = accountToken(TrainingFixtures.fakePhoneNumber(), "PROVIDER");
		String customer = accountToken(TrainingFixtures.fakePhoneNumber(), "CUSTOMER");
		String mine = MY + "/certifications";
		call(HttpMethod.GET, mine, mine, null, provider, 404);
		call(HttpMethod.GET, mine, mine, null, customer, 403);
		call(HttpMethod.GET, mine, mine, null, this.admin, 403);
		call(HttpMethod.GET, mine, mine, null, null, 401);
		UUID account = UUID.fromString((String) this.api.me(provider).json().get("id"));
		this.fixtures.link(record.id(), account);
		Map<String, Object> ladder = call(HttpMethod.GET, mine, mine, null, provider, 200).json();
		assertThat(ladder.toString()).contains("completed=false").doesNotContain("currentLevel");
		Provider linked = new Provider(record.id(), account);
		this.fixtures.pass(linked, first.id());
		this.fixtures.pass(linked, second.id());
		Map<String, Object> climbed = call(HttpMethod.GET, mine, mine, null, provider, 200).json();
		assertThat(climbed.toString()).contains("currentLevel={code=level-2", "status=ACTIVE", "expiresOn=");
		call(HttpMethod.GET, mine, mine, null, "UG", provider, 403);

		Map<String, Object> page = call(HttpMethod.GET, AWARDS,
				AWARDS + "?providerId=" + record.id() + "&skillCode=" + TrainingFixtures.SKILL
						+ "&status=ACTIVE&status=REVOKED&limit=1",
				null, records, 200)
			.json();
		assertThat(page).containsKey("nextCursor");
		call(HttpMethod.GET, AWARDS, AWARDS + "?cursor=" + page.get("nextCursor"), null, records, 200);
		call(HttpMethod.GET, AWARDS, AWARDS + "?levelCode=level-1", null, records, 200);
		call(HttpMethod.GET, AWARDS, AWARDS + "?status=ACTIVE&status=ACTIVE", null, records, 400);
		call(HttpMethod.GET, AWARDS, AWARDS + "?status=GRANTED", null, records, 400);
		call(HttpMethod.GET, AWARDS, AWARDS + "?limit=0", null, records, 400);
		call(HttpMethod.GET, AWARDS, AWARDS + "?cursor=not-a-cursor", null, records, 400);
		call(HttpMethod.GET, AWARDS, AWARDS, null, this.viewer, 403);
		call(HttpMethod.GET, AWARDS, AWARDS, null, null, records, 400);

		String awardId = (String) ((List<Map<String, Object>>) page.get("items")).getFirst().get("id");
		String revocation = AWARDS + "/{awardId}/revocation";
		String revoke = AWARDS + "/" + awardId + "/revocation";
		call(HttpMethod.POST, revocation, revoke, Map.of("reason", "Test reason"), records, 403);
		call(HttpMethod.POST, revocation, revoke, Map.of(), this.admin, 400);
		call(HttpMethod.POST, revocation, AWARDS + "/" + UuidV7.next() + "/revocation", Map.of("reason", "Test reason"),
				this.admin, 404);
		Map<String, Object> revoked = call(HttpMethod.POST, revocation, revoke, Map.of("reason", "Test reason"),
				this.admin, 200)
			.json();
		assertThat(revoked.get("status")).isEqualTo("REVOKED");
		assertThat(revoked.get("endedBy")).isEqualTo(Map.of("type", "STAFF", "staffId",
				this.api.me(this.admin).json().get("id")));
		Map<String, Object> again = call(HttpMethod.POST, revocation, revoke, Map.of("reason", "Test reason"),
				this.admin, 409)
			.json();
		assertThat(again.get("type")).isEqualTo(TrainingStateConflictException.TYPE);

		String module = MODULES + "/" + first.id();
		Map<String, Object> required = call(HttpMethod.GET, MODULE, module, null, this.admin, 200).json();
		assertThat(required.get("requiredBy"))
			.isEqualTo(List.of(Map.of("skillCode", TrainingFixtures.SKILL, "levelCode", "level-1")));
		call(HttpMethod.POST, MODULE + "/retirement", module + "/retirement",
				Map.of("lockVersion", required.get("lockVersion"), "reason", "Test reason"), this.admin, 409);
	}

	@Test
	@SuppressWarnings("unchecked")
	void theStaffRecordOperationsMatchTheContract() {
		Instant now = this.clock.instant();
		String records = this.identity.staffToken(
				this.identity.staffUser("training-records", List.of("ET"), "training.view-records"), now);
		String trainer = this.identity.staffToken(this.identity.staffUser("training-trainer", List.of("ET"),
				"training.record-sign-offs", "training.view-records"), now);
		String certifier = this.identity.staffToken(this.identity.staffUser("training-certifier", List.of("ET"),
				"training.manage-certifications", "training.view-records"), now);
		TrainingModuleView module = this.fixtures.published(true, true);
		TrainingModuleView noSignOff = this.fixtures.published(true, false);
		Provider provider = this.fixtures.provider();
		MyQuizAttemptView passed = this.fixtures.pass(provider, module.id());
		String base = "/api/v1/admin/training/providers/";

		String queue = "/api/v1/admin/training/sign-off-queue";
		Map<String, Object> waiting = call(HttpMethod.GET, queue, queue + "?moduleId=" + module.id(), null, records, 200)
			.json();
		assertThat((List<Map<String, Object>>) waiting.get("items")).singleElement()
			.satisfies(item -> assertThat(item.get("providerId")).isEqualTo(provider.id().toString()));
		call(HttpMethod.GET, queue, queue + "?cursor=not-a-cursor", null, records, 400);
		call(HttpMethod.GET, queue, queue + "?limit=0", null, records, 400);
		call(HttpMethod.GET, queue, queue, null, null, records, 400);
		call(HttpMethod.GET, queue, queue, null, this.viewer, 403);
		call(HttpMethod.GET, queue, queue, null, null, 401);

		String signOffs = base + "{providerId}/practical-sign-offs";
		String signOffsOf = base + provider.id() + "/practical-sign-offs";
		Map<String, Object> input = Map.of("moduleId", module.id(), "outcome", "COMPETENT", "assessedOn",
				java.time.LocalDate.ofInstant(now, java.time.ZoneId.of("Africa/Addis_Ababa")).toString(), "note",
				"Test note");
		Map<String, String> key = Map.of("Idempotency-Key", TrainingFixtures.idempotencyKey());
		call(HttpMethod.POST, signOffs, signOffsOf, input, records, key, 403);
		call(HttpMethod.POST, signOffs, signOffsOf, input, certifier, key, 403);
		call(HttpMethod.POST, signOffs, signOffsOf, Map.of("moduleId", module.id()), trainer, key, 400);
		call(HttpMethod.POST, signOffs, base + UuidV7.next() + "/practical-sign-offs", input, trainer,
				Map.of("Idempotency-Key", TrainingFixtures.idempotencyKey()), 404);
		call(HttpMethod.POST, signOffs, signOffsOf, Map.of("moduleId", noSignOff.id(), "outcome", "COMPETENT",
				"assessedOn", input.get("assessedOn")), trainer, Map.of("Idempotency-Key", TrainingFixtures.idempotencyKey()),
				409);
		Map<String, Object> future = call(HttpMethod.POST, signOffs, signOffsOf, Map.of("moduleId", module.id(),
				"outcome", "COMPETENT", "assessedOn", "2999-01-01"), trainer,
				Map.of("Idempotency-Key", TrainingFixtures.idempotencyKey()), 422)
			.json();
		assertThat(future.toString()).contains("in_future");
		Map<String, Object> recorded = call(HttpMethod.POST, signOffs, signOffsOf, input, trainer, key, 201).json();
		assertThat(recorded.get("status")).isEqualTo("RECORDED");
		assertThat(recorded.get("trainer")).isEqualTo(Map.of("type", "STAFF", "staffId",
				this.api.me(trainer).json().get("id")));
		assertThat(call(HttpMethod.POST, signOffs, signOffsOf, input, trainer, key, 201).json().get("id"))
			.isEqualTo(recorded.get("id"));

		String record = base + "{providerId}";
		Map<String, Object> got = call(HttpMethod.GET, record, base + provider.id(), null, records, 200).json();
		assertThat(got.toString()).contains("status=COMPLETED", "signOffId=" + recorded.get("id"));
		call(HttpMethod.GET, record, base + UuidV7.next(), null, records, 404);
		call(HttpMethod.GET, record, base + provider.id(), null, this.viewer, 403);

		String attempts = base + "{providerId}/quiz-attempts";
		Map<String, Object> listed = call(HttpMethod.GET, attempts,
				base + provider.id() + "/quiz-attempts?moduleId=" + module.id() + "&limit=1", null, records, 200)
			.json();
		assertThat(listed.toString()).contains("correct=true", "outcome=PASSED");
		call(HttpMethod.GET, attempts, base + UuidV7.next() + "/quiz-attempts", null, records, 404);
		call(HttpMethod.GET, attempts, base + provider.id() + "/quiz-attempts?cursor=not-a-cursor", null, records, 400);

		String voiding = base + "{providerId}/practical-sign-offs/{signOffId}/voiding";
		String voidSignOff = signOffsOf + "/" + recorded.get("id") + "/voiding";
		Map<String, Object> reason = Map.of("reason", "Test reason");
		call(HttpMethod.POST, voiding, voidSignOff, reason, certifier, 403);
		call(HttpMethod.POST, voiding, voidSignOff, Map.of(), trainer, 400);
		call(HttpMethod.POST, voiding, signOffsOf + "/" + UuidV7.next() + "/voiding", reason, trainer, 404);
		Map<String, Object> voided = call(HttpMethod.POST, voiding, voidSignOff, reason, trainer, 200).json();
		assertThat(voided.get("status")).isEqualTo("VOIDED");
		assertThat(voided.get("voidReason")).isEqualTo("Test reason");
		call(HttpMethod.POST, voiding, voidSignOff, reason, trainer, 409);

		String attemptVoiding = base + "{providerId}/quiz-attempts/{attemptId}/voiding";
		String voidAttempt = base + provider.id() + "/quiz-attempts/" + passed.attemptId() + "/voiding";
		call(HttpMethod.POST, attemptVoiding, voidAttempt, reason, trainer, 403);
		call(HttpMethod.POST, attemptVoiding, base + provider.id() + "/quiz-attempts/" + UuidV7.next() + "/voiding",
				reason, certifier, 404);
		Map<String, Object> voidedAttempt = call(HttpMethod.POST, attemptVoiding, voidAttempt, reason, certifier, 200)
			.json();
		assertThat(voidedAttempt.get("status")).isEqualTo("VOIDED");
		call(HttpMethod.POST, attemptVoiding, voidAttempt, reason, certifier, 409);
		call(HttpMethod.POST, attemptVoiding, voidAttempt, reason, null, 401);
	}

	@TestFactory
	Stream<DynamicTest> documentedExamplesMatchTheirSchemas() {
		List<DynamicTest> tests = new ArrayList<>();
		this.contract.pathItems().forEach((path, item) -> {
			if (!path.startsWith("/api/v1/admin/training/") && !path.startsWith(MY + "/")) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (!Set.of("get", "post", "put", "patch", "delete").contains(method)
						|| OpenApiContract.isPlanned(item.child(method))) {
					continue;
				}
				for (String status : item.child(method).child("responses").node().keySet()) {
					OpenApiContract.Response response = this.contract.response(method, path, Integer.parseInt(status));
					if (!this.contract.resolve(response.node()).node().containsKey("content")) {
						continue;
					}
					for (String mediaType : response.mediaTypes()) {
						examples(response, mediaType).forEach((name, example) -> tests.add(DynamicTest.dynamicTest(
								method.toUpperCase(Locale.ROOT) + " " + path + " " + status + " " + name,
								() -> assertThat(this.contract.violations(example, response.schema(mediaType))).isEmpty())));
					}
				}
			}
		});
		assertThat(tests).hasSizeGreaterThan(20);
		return tests.stream();
	}

	// --- Helpers ---

	private Map<String, @Nullable Object> examples(OpenApiContract.Response response, String mediaType) {
		Map<String, @Nullable Object> examples = new LinkedHashMap<>();
		if (response.example(mediaType) != null) {
			examples.put("example", response.example(mediaType));
		}
		OpenApiContract.Node content = this.contract.resolve(response.node()).child("content").child(mediaType);
		if (content.node().containsKey("examples")) {
			OpenApiContract.Node named = content.child("examples");
			for (String name : named.node().keySet()) {
				examples.put(name, this.contract.resolve(named.child(name)).node().get("value"));
			}
		}
		return examples;
	}

	/** Signs a customer or provider in with a phone OTP, as the apps do. */
	private String accountToken(String phone, String accountType) {
		IdentityApi.Answer challenge = this.api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-training");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, int status) {
		return call(method, contractPath, path, body, "ET", token, Map.of(), status);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String market, @Nullable String token, int status) {
		return call(method, contractPath, path, body, market, token, Map.of(), status);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, Map<String, String> headers, int status) {
		return call(method, contractPath, path, body, "ET", token, headers, status);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String market, @Nullable String token, Map<String, String> headers, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token, headers);

		assertThat(answer.status()).as("%s %s: %s", method, path, answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.mediaTypes()).as("%s %s media type", method, path).containsExactly(answer.contentType());
		assertThat(documented.headers()).as("%s %s headers", method, path)
			.allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header).isNotNull());
		assertThat(this.contract.violations(answer.parsed(), documented.schema(answer.contentType())))
			.as("%s %s %s body", method, path, status)
			.isEmpty();
		return answer;
	}

}
