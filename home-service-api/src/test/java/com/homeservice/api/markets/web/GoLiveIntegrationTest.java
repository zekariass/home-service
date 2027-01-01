package com.homeservice.api.markets.web;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.MarketPackItem;
import com.homeservice.api.markets.MarketSetupFixtures;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static com.homeservice.api.markets.web.MarketSetupApi.body;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Market Pack and go-live (markets.yaml, MARKET PACK, GO-LIVE, LOCK ORDER; Plan D16), over
 * HTTP and against the contract: a super admin requests, only the owner account approves, never its
 * own request, only the fingerprint it reviewed and that is current, and the market row keeps
 * set-up writes and go-live apart.
 */
@IntegrationTest
class GoLiveIntegrationTest {

	static final Instant NOW = Instant.parse("2031-03-02T08:00:00Z");

	static final String MARKETS = "/api/v1/admin/markets";

	static final String PACK = "/api/v1/admin/markets/{code}/pack";

	static final String EVIDENCE = "/api/v1/admin/markets/{code}/pack/items/{item}/evidence";

	static final String WITHDRAW_EVIDENCE = "/api/v1/admin/markets/{code}/pack/items/{item}/evidence/withdrawal";

	static final String REQUESTS = "/api/v1/admin/markets/{code}/go-live-requests";

	static final String REQUEST = "/api/v1/admin/markets/{code}/go-live-requests/{requestId}";

	static final String WITHDRAWAL = "/api/v1/admin/markets/{code}/go-live-requests/{requestId}/withdrawal";

	static final String DECISION = "/api/v1/admin/markets/{code}/go-live-requests/{requestId}/decision";

	static final String LIST = "/api/v1/admin/go-live-requests";

	/** The owner account of the test profile (application.yaml, home-service.identity.owner-account). */
	static final String OWNER_SUBJECT = "test-owner-account";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	StatusHistory history;

	@Autowired
	AuditLog audit;

	IdentityTestData identity;

	MarketSetupApi api;

	MarketSetupFixtures fixtures;

	String superAdmin;

	UUID ownerId;

	String owner;

	final List<UUID> created = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new MarketSetupApi(this.port);
		this.fixtures = new MarketSetupFixtures(this.jdbc);
		this.superAdmin = token(MarketSetupFixtures.SUPER_ADMIN);
		this.ownerId = this.identity.staffUser(OWNER_SUBJECT, List.of("ET"));
		this.owner = this.identity.staffToken(this.ownerId, NOW);
	}

	@AfterEach
	void tearDown() {
		this.created.forEach(this.fixtures::backToDraft);
		this.fixtures.removeZones();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	// --- Market Pack ---

	@Test
	@SuppressWarnings("unchecked")
	void aNewMarketsPackShowsWhatIsCheckedWhatIsMissingAndFailsClosedOnChecksThatDoNotExistYet() {
		String code = newMarket();
		Map<String, Object> pack = this.api.call(HttpMethod.GET, pack(code), PACK, null, this.superAdmin, 200).json();
		assertThat(pack).containsEntry("marketCode", code).containsEntry("marketStatus", "DRAFT").containsEntry("complete", false);
		Map<String, Map<String, Object>> items = byCode((List<Map<String, Object>>) pack.get("items"));
		assertThat(items).hasSize(MarketPackItem.values().length);
		assertThat(items.get("CURRENCY_AND_ROUNDING")).containsEntry("status", "PASSED").containsEntry("packSection", 2);
		assertThat(items.get("COVERAGE_ZONES")).containsEntry("status", "FAILED")
			.containsEntry("failures", List.of(Map.of("code", "no_active_zone")));
		assertThat(items.get("NO_SCHEDULED_SETTINGS_VERSIONS")).containsEntry("status", "PASSED")
			.doesNotContainKey("packSection");
		assertThat(items.get("TEST_PAYMENT_RECONCILED")).containsEntry("status", "FAILED")
			.containsEntry("failures", List.of(Map.of("code", "not_available_yet")));
		assertThat(items.get("LICENCES")).containsEntry("status", "MISSING").containsEntry("notApplicableAllowed", true);
		assertThat(items.get("LEGAL_ENTITY")).containsEntry("kind", "EVIDENCE").containsEntry("notApplicableAllowed", false);
		assertThat(((List<Map<String, Object>>) pack.get("items")).getFirst()).containsEntry("code", "LEGAL_ENTITY");
	}

	@Test
	@SuppressWarnings("unchecked")
	void uganda_withoutAGeneralSectionOrAnActiveZone_failsClosed() {
		Map<String, Object> pack = this.api.call(HttpMethod.GET, pack("UG"), PACK, null, this.superAdmin, 200).json();
		Map<String, Map<String, Object>> items = byCode((List<Map<String, Object>>) pack.get("items"));
		assertThat(items.get("CURRENCY_AND_ROUNDING")).containsEntry("failures",
				List.of(Map.of("code", "section_not_in_effect", "section", "general")));
		assertThat((List<Map<String, Object>>) items.get("COVERAGE_ZONES").get("failures"))
			.extracting(failure -> failure.get("code"))
			.containsExactly("no_active_zone");
	}

	@Test
	@SuppressWarnings("unchecked")
	void anActiveIllustrativeZoneFailsTheCoverageCheckEvenBesideARealOne() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		this.fixtures.activeZone(marketId, NOW);
		UUID sample = this.fixtures.activeZone(marketId, NOW, true);
		Map<String, Object> pack = this.api.call(HttpMethod.GET, pack(code), PACK, null, this.superAdmin, 200).json();
		assertThat(byCode((List<Map<String, Object>>) pack.get("items")).get("COVERAGE_ZONES"))
			.containsEntry("status", "FAILED")
			.containsEntry("failures", List.of(Map.of("code", "zone_illustrative", "subject", sample.toString())));
	}

	@Test
	void evidenceIsRecordedWithItsLockVersionAndWithdrawnBackToMissing() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		Map<String, Object> recorded = record(code, "TAX_ADVISOR_APPROVED",
				body("outcome", "RECORDED", "reference", "EXAMPLE-LETTER-1", "note", "Example note"), 200);
		assertThat(recorded).containsEntry("status", "RECORDED");
		@SuppressWarnings("unchecked")
		Map<String, Object> evidence = (Map<String, Object>) recorded.get("evidence");
		assertThat(evidence).containsEntry("reference", "EXAMPLE-LETTER-1").containsEntry("lockVersion", 1);

		// Nobody overwrites evidence they have not seen.
		assertProblem(record(code, "TAX_ADVISOR_APPROVED", body("outcome", "RECORDED", "reference", "OTHER"), 409),
				"concurrent-change");
		assertProblem(record(code, "TAX_ADVISOR_APPROVED",
				body("lockVersion", 0, "outcome", "RECORDED", "reference", "OTHER"), 409), "concurrent-change");
		record(code, "TAX_ADVISOR_APPROVED", body("lockVersion", 1, "outcome", "RECORDED", "reference", "EXAMPLE-LETTER-2"),
				200);

		// NOT_APPLICABLE only where allowed (Q10); automatic items take no evidence.
		assertErrors(record(code, "LEGAL_ENTITY", body("outcome", "NOT_APPLICABLE", "reference", "EXAMPLE"), 422),
				"/outcome", "not_applicable_not_allowed");
		record(code, "LICENCES", body("outcome", "NOT_APPLICABLE", "reference", "EXAMPLE-COUNSEL-NOTE"), 200);
		assertErrors(record(code, "COVERAGE_ZONES", body("outcome", "RECORDED", "reference", "EXAMPLE"), 422), "",
				"automatic_item");

		Map<String, Object> withdrawn = this.api
			.idempotent(HttpMethod.POST, pack(code) + "/items/TAX_ADVISOR_APPROVED/evidence/withdrawal",
					WITHDRAW_EVIDENCE, body("lockVersion", 2, "reason", "Older tax version"), this.superAdmin, 200)
			.json();
		assertThat(withdrawn).containsEntry("status", "MISSING").doesNotContainKey("evidence");
		assertProblem(this.api
			.idempotent(HttpMethod.POST, pack(code) + "/items/TAX_ADVISOR_APPROVED/evidence/withdrawal",
					WITHDRAW_EVIDENCE, body("lockVersion", 3, "reason", "Again"), this.superAdmin, 409)
			.json(), "market-state-conflict");

		UUID recordId = this.jdbc
			.sql("select id from market_pack_evidence where market_id = :m and item = 'TAX_ADVISOR_APPROVED'")
			.param("m", marketId)
			.query(UUID.class)
			.single();
		List<StatusHistoryEntry> timeline = MarketScope.call(marketId,
				() -> this.history.timeline(marketId, "markets.pack-evidence", recordId));
		assertThat(timeline).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("MISSING", "RECORDED", "RECORDED", "MISSING");
		List<AuditEntry> audited = MarketScope.call(marketId,
				() -> this.audit.entriesFor(marketId, "markets.pack-evidence", recordId.toString()));
		assertThat(audited).extracting(AuditEntry::action)
			.containsExactly("markets.pack-evidence.recorded", "markets.pack-evidence.recorded",
					"markets.pack-evidence.withdrawn");
		assertThat(audited.getFirst().details()).contains("EXAMPLE-LETTER-1").doesNotContain("Example note");
	}

	/**
	 * Two first recordings of the same item both pass the FOR SHARE lock. The second waits on the
	 * unique (market, item) index for the first and, once it commits, is answered as a concurrent
	 * change (409), not a server error.
	 */
	@Test
	void aSecondFirstRecordingOfTheSameItemIsAConcurrentChange() throws Exception {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		CountDownLatch inserted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> first = CompletableFuture.runAsync(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("""
					insert into market_pack_evidence (id, market_id, item, status, version, created_at, updated_at)
					values (:id, :market, 'SUPPORT_READY', 'MISSING', 0, :at, :at)""")
				.param("id", UuidV7.next())
				.param("market", marketId)
				.param("at", java.sql.Timestamp.from(NOW))
				.update();
			inserted.countDown();
			await(release);
		}));
		assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<IdentityApi.Answer> second = CompletableFuture
			.supplyAsync(() -> this.api.raw().exchange(HttpMethod.PUT, pack(code) + "/items/SUPPORT_READY/evidence",
					body("outcome", "RECORDED", "reference", "EXAMPLE-1"), null, this.superAdmin));
		awaitLockWait("%market_pack_evidence%");
		release.countDown();
		first.get(10, TimeUnit.SECONDS);
		IdentityApi.Answer answer = second.get(20, TimeUnit.SECONDS);
		assertThat(answer.status()).as(answer.body()).isEqualTo(409);
		assertThat(answer.string("type")).isEqualTo("urn:home-service:problem:concurrent-change");
	}

	@Test
	void recordingEvidenceNeedsThePermission() {
		String code = newMarket();
		String viewer = token("markets.view-setup");
		this.api.call(HttpMethod.PUT, pack(code) + "/items/LEGAL_ENTITY/evidence", EVIDENCE,
				body("outcome", "RECORDED", "reference", "EXAMPLE"), viewer, 403);
	}

	@Test
	void theFingerprintFollowsTheMarketsOwnConfiguration() {
		String code = newMarket();
		String before = fingerprint(code);
		assertThat(fingerprint(code)).isEqualTo(before);
		record(code, "BANKING", body("outcome", "RECORDED", "reference", "EXAMPLE-BANK"), 200);
		String afterEvidence = fingerprint(code);
		assertThat(afterEvidence).isNotEqualTo(before);
		this.fixtures.activeZone(this.fixtures.marketId(code), NOW);
		assertThat(fingerprint(code)).isNotEqualTo(afterEvidence);
	}

	// --- Go-live ---

	@Test
	void aSuperAdminRequestsAndOnlyTheOwnerApprovesTheReviewedPackAndTheMarketGoesLive() {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		String fingerprint = fingerprint(code);
		Map<String, Object> request = requestGoLive(code, this.superAdmin, 201).json();
		assertThat(request).containsEntry("status", "PENDING")
			.containsEntry("packFingerprint", fingerprint)
			.containsEntry("lockVersion", 0)
			.containsEntry("callerCanDecide", false);
		String requestId = (String) request.get("id");
		assertThat(this.api.call(HttpMethod.GET, requestPath(code, requestId), REQUEST, null, this.owner, 200).json())
			.containsEntry("callerCanDecide", true);
		assertThat(this.api.call(HttpMethod.GET, MARKETS + "/" + code, "/api/v1/admin/markets/{code}", null, this.owner,
				200)
			.json()).containsEntry("pendingGoLiveRequestId", requestId);

		Map<String, Object> approved = decide(code, requestId, approve(0, fingerprint), this.owner, 200).json();
		assertThat(approved).containsEntry("status", "APPROVED")
			.containsEntry("decidedBy", this.ownerId.toString())
			.containsEntry("decidedAt", NOW.toString())
			.containsEntry("callerCanDecide", false);
		assertThat(this.api.call(HttpMethod.GET, MARKETS + "/" + code, "/api/v1/admin/markets/{code}", null,
				this.superAdmin, 200)
			.json()).containsEntry("status", "LIVE").containsEntry("liveSince", NOW.toString());
		assertThat(this.api.raw().get("/api/v1/markets/" + code, null, null).status()).isEqualTo(200);

		List<StatusHistoryEntry> market = MarketScope.call(marketId,
				() -> this.history.timeline(marketId, "markets.market", marketId));
		assertThat(market).extracting(StatusHistoryEntry::newStatus).containsExactly("DRAFT", "LIVE");
		assertThat(market.getLast().actor()).isEqualTo(Actor.system("markets-go-live"));
		assertThat(actions(marketId, "markets.go-live-request", requestId)).containsExactly("markets.go-live.requested",
				"markets.go-live.approved");
		assertThat(actions(marketId, "markets.market", marketId.toString())).containsExactly("markets.market.created",
				"markets.market.went-live");
	}

	@Test
	void theRequestIsRefusedWhileThePackIsIncompleteAndWhileAnotherIsPending() {
		String code = newMarket();
		IdentityApi.Answer incomplete = requestGoLive(code, this.superAdmin, 409);
		assertProblem(incomplete.json(), "market-pack-incomplete");
		assertThat(incomplete.json().get("items")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
			.contains("COVERAGE_ZONES", "TEST_PAYMENT_RECONCILED", "LEGAL_ENTITY")
			.doesNotContain("CURRENCY_AND_ROUNDING");

		String complete = completeMarket();
		requestGoLive(complete, this.superAdmin, 201);
		assertProblem(requestGoLive(complete, this.superAdmin, 409).json(), "go-live-request-pending");
		assertProblem(requestGoLive("ET", this.superAdmin, 409).json(), "market-state-conflict");
	}

	@Test
	void requestingNeedsTheRequestPermission() {
		String code = completeMarket();
		requestGoLive(code, token("markets.view-setup", "markets.record-pack-evidence"), 403);
	}

	@Test
	void theOwnerAccountCannotRequestAndTheRefusalIsAudited() {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		assertProblem(requestGoLive(code, this.owner, 403).json(), "go-live-own-request");
		assertThat(actions(marketId, "markets.market", marketId.toString())).contains("markets.go-live.request-refused");
	}

	@Test
	void nobodyButTheOwnerAccountDecidesWhateverTheirPermissionsAndTheRefusalIsAudited() {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		String everything = token(MarketSetupFixtures.SUPER_ADMIN);
		assertProblem(decide(code, requestId, approve(0, fingerprint(code)), everything, 403).json(), "go-live-owner-only");
		assertProblem(decide(code, requestId, reject(0), this.superAdmin, 403).json(), "go-live-owner-only");
		// A staff user without access to the market's set-up is refused too, but leaves no audit
		// entry: otherwise anyone signed in could flood the market's audit chain.
		String noAccess = token();
		assertProblem(decide(code, requestId, approve(0, fingerprint(code)), noAccess, 403).json(), "go-live-owner-only");
		assertProblem(decide(code, requestId, reject(0), noAccess, 403).json(), "go-live-owner-only");
		assertThat(actions(marketId, "markets.go-live-request", requestId)).containsExactly("markets.go-live.requested",
				"markets.go-live.decision-refused", "markets.go-live.decision-refused");
		assertThat(this.api.call(HttpMethod.GET, requestPath(code, requestId), REQUEST, null, this.superAdmin, 200).json())
			.containsEntry("status", "PENDING");
	}

	@Test
	void theOwnerNeverApprovesARequestTheOwnerAccountMade() {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		UUID requestId = ownersOwnRequest(marketId, fingerprint(code));
		assertProblem(decide(code, requestId.toString(), approve(0, fingerprint(code)), this.owner, 403).json(),
				"go-live-own-request");
		assertThat(actions(marketId, "markets.go-live-request", requestId.toString()))
			.containsExactly("markets.go-live.decision-refused");
	}

	@Test
	void theOwnersDecisionNeedsARecentSignIn() {
		String code = completeMarket();
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		String stale = this.identity.staffToken(this.ownerId, NOW.minus(Duration.ofDays(1)));
		IdentityApi.Answer answer = this.api.call(HttpMethod.POST, requestPath(code, requestId) + "/decision", DECISION,
				approve(0, fingerprint(code)), stale, 401, MarketSetupApi.key(), null);
		assertThat(answer.string("type")).isEqualTo("urn:home-service:problem:step-up-required");
	}

	@Test
	void theOwnerApprovesOnlyTheRequestedFingerprintAndOnlyWhileItIsCurrent() {
		String code = completeMarket();
		String requested = fingerprint(code);
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		assertProblem(decide(code, requestId, approve(0, "0".repeat(64)), this.owner, 409).json(), "go-live-request-stale");

		// Set-up continues while a request is pending; any change makes the request unapprovable.
		this.fixtures.activeZone(this.fixtures.marketId(code), NOW);
		assertThat(fingerprint(code)).isNotEqualTo(requested);
		assertProblem(decide(code, requestId, approve(0, requested), this.owner, 409).json(), "go-live-request-stale");
		assertProblem(decide(code, requestId, approve(0, fingerprint(code)), this.owner, 409).json(),
				"go-live-request-stale");
		assertThat(this.api.call(HttpMethod.GET, MARKETS + "/" + code, "/api/v1/admin/markets/{code}", null,
				this.superAdmin, 200)
			.json()).containsEntry("status", "DRAFT");
	}

	@Test
	void theApprovalEvaluatesThePackAgain() {
		String code = completeMarket();
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		String fingerprint = fingerprint(code);
		MarketSetupFixtures.failOtherModulesChecks(this.fixtures.marketId(code));
		IdentityApi.Answer refused = decide(code, requestId, approve(0, fingerprint), this.owner, 409);
		assertProblem(refused.json(), "market-pack-incomplete");
		assertThat(this.api.call(HttpMethod.GET, requestPath(code, requestId), REQUEST, null, this.owner, 200).json())
			.containsEntry("status", "PENDING");
	}

	@Test
	void theOwnerRejectsWithAReasonAndAnotherRequestCanBeMade() {
		String code = completeMarket();
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		assertProblem(decide(code, requestId, reject(1), this.owner, 409).json(), "concurrent-change");
		Map<String, Object> rejected = decide(code, requestId, reject(0), this.owner, 200).json();
		assertThat(rejected).containsEntry("status", "REJECTED").containsEntry("decisionReason", "Not yet (example)");
		assertProblem(decide(code, requestId, reject(1), this.owner, 409).json(), "go-live-request-state-conflict");
		requestGoLive(code, this.superAdmin, 201);
	}

	@Test
	void aSuperAdminWithdrawsAPendingRequest() {
		String code = completeMarket();
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		String otherSuperAdmin = token(MarketSetupFixtures.SUPER_ADMIN);
		assertProblem(this.api
			.idempotent(HttpMethod.POST, requestPath(code, requestId) + "/withdrawal", WITHDRAWAL,
					body("lockVersion", 3, "reason", "Repeat the payout test"), otherSuperAdmin, 409)
			.json(), "concurrent-change");
		Map<String, Object> withdrawn = this.api
			.idempotent(HttpMethod.POST, requestPath(code, requestId) + "/withdrawal", WITHDRAWAL,
					body("lockVersion", 0, "reason", "Repeat the payout test"), otherSuperAdmin, 200)
			.json();
		assertThat(withdrawn).containsEntry("status", "WITHDRAWN").containsEntry("withdrawalReason", "Repeat the payout test");
		assertProblem(decide(code, requestId, approve(1, fingerprint(code)), this.owner, 409).json(),
				"go-live-request-state-conflict");
		requestGoLive(code, this.superAdmin, 201);
	}

	@Test
	void aRepeatedDecisionWithTheSameKeyReturnsTheDecidedRequest() {
		String code = completeMarket();
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		Map<String, String> key = MarketSetupApi.key();
		Map<String, Object> body = approve(0, fingerprint(code));
		this.api.call(HttpMethod.POST, requestPath(code, requestId) + "/decision", DECISION, body, this.owner, 200, key,
				null);
		assertThat(this.api.call(HttpMethod.POST, requestPath(code, requestId) + "/decision", DECISION, body, this.owner,
				200, key, null)
			.json()).containsEntry("status", "APPROVED");
	}

	// --- The list across the markets of this cell ---

	/**
	 * The owner finds what to decide in the list of this cell's requests (listAdminGoLiveRequests);
	 * other staff see the requests of the markets in which they hold markets.view-setup, a page at a
	 * time, newest first.
	 */
	@Test
	@SuppressWarnings("unchecked")
	void theOwnerListsTheCellsRequestsToDecideAndOtherStaffSeeTheirMarketsOnes() {
		String code = completeMarket();
		String first = requestGoLive(code, this.superAdmin, 201).string("id");
		withdrawRequest(code, first);
		String second = requestGoLive(code, this.superAdmin, 201).string("id");

		List<Map<String, Object>> owners = listRequests("?market=" + code, this.owner);
		assertThat(owners).singleElement().satisfies(request -> assertThat(request).containsEntry("id", second)
			.containsEntry("marketCode", code)
			.containsEntry("status", "PENDING")
			.containsEntry("callerCanDecide", true));
		assertThat(listRequests("", this.owner)).extracting(request -> request.get("id")).contains(second)
			.doesNotContain(first);
		assertThat(listRequests("?market=" + code, this.superAdmin)).singleElement()
			.satisfies(request -> assertThat(request).containsEntry("callerCanDecide", false));
		String anotherSuperAdmin = token(MarketSetupFixtures.SUPER_ADMIN);
		assertThat(listRequests("?market=" + code, anotherSuperAdmin)).singleElement()
			.satisfies(request -> assertThat(request).containsEntry("callerCanDecide", false));
		String ownCode = newMarket();
		UUID ownRequest = ownersOwnRequest(this.fixtures.marketId(ownCode), "0".repeat(64));
		assertThat(listRequests("?market=" + ownCode, this.owner)).singleElement()
			.satisfies(request -> assertThat(request).containsEntry("id", ownRequest.toString())
				.containsEntry("callerCanDecide", false));
		String ethiopiaViewer = token("markets.view-setup");
		assertThat(listRequests("?market=" + code, ethiopiaViewer)).isEmpty();
		assertThat(listRequests("", ethiopiaViewer)).extracting(request -> request.get("marketCode"))
			.doesNotContain(code);

		withdrawRequest(code, second);
		Map<String, Object> page = this.api
			.call(HttpMethod.GET, LIST + "?status=WITHDRAWN&limit=1&market=" + code, LIST, null, this.owner, 200)
			.json();
		assertThat((List<Map<String, Object>>) page.get("items")).extracting(request -> request.get("id"))
			.containsExactly(second);
		Map<String, Object> next = this.api
			.call(HttpMethod.GET, LIST + "?status=WITHDRAWN&limit=1&market=" + code + "&cursor=" + page.get("nextCursor"),
					LIST, null, this.owner, 200)
			.json();
		assertThat((List<Map<String, Object>>) next.get("items")).extracting(request -> request.get("id"))
			.containsExactly(first);
		assertThat(next).doesNotContainKey("nextCursor");
		assertThat(listRequests("?market=" + code, this.owner)).isEmpty();
		this.api.call(HttpMethod.GET, LIST + "?cursor=not-a-cursor", LIST, null, this.owner, 400);
		this.api.call(HttpMethod.GET, LIST + "?limit=0", LIST, null, this.owner, 400);
		this.api.call(HttpMethod.GET, LIST + "?market=xa", LIST, null, this.owner, 400);
		this.api.call(HttpMethod.GET, LIST, LIST, null, null, 401);
	}

	// --- Lock order ---

	/**
	 * A set-up write that holds the market row FOR SHARE when the owner approves: the approval waits
	 * for it, then sees its change in the fingerprint and refuses the stale request.
	 */
	@Test
	void theApprovalWaitsForASetupWriteAndThenSeesItsChange() throws Exception {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		String fingerprint = fingerprint(code);
		String requestId = requestGoLive(code, this.superAdmin, 201).string("id");
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> setupWrite = CompletableFuture.runAsync(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("select id from markets where id = :id for share").param("id", marketId).query(UUID.class).single();
			locked.countDown();
			await(release);
			this.jdbc.sql("update market_pack_evidence set version = version + 1 where market_id = :m and item = 'SUPPORT_READY'")
				.param("m", marketId)
				.update();
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<IdentityApi.Answer> approval = CompletableFuture
			.supplyAsync(() -> this.api.raw().exchange(HttpMethod.POST, requestPath(code, requestId) + "/decision",
					approve(0, fingerprint), null, this.owner, MarketSetupApi.key()));
		awaitLockWait();
		release.countDown();
		setupWrite.get(10, TimeUnit.SECONDS);
		IdentityApi.Answer answer = approval.get(20, TimeUnit.SECONDS);
		assertThat(answer.status()).as(answer.body()).isEqualTo(409);
		assertThat(answer.string("type")).isEqualTo("urn:home-service:problem:go-live-request-stale");
	}

	/**
	 * A set-up write that arrives while the go-live path holds the market row FOR UPDATE waits, and
	 * then runs under the rules of the market's new status: LIVE, where the DRAFT-only grant of the
	 * super admins (Q1 placeholder) no longer counts.
	 */
	@Test
	void aSetupWriteWaitsForGoLiveAndThenRunsUnderTheLiveRules() throws Exception {
		String code = completeMarket();
		UUID marketId = this.fixtures.marketId(code);
		String cellWide = token(MarketSetupFixtures.SUPER_ADMIN);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> goLive = CompletableFuture.runAsync(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("select id from markets where id = :id for update").param("id", marketId).query(UUID.class).single();
			locked.countDown();
			await(release);
			this.jdbc.sql("update markets set active = true, live_since = :at where id = :id")
				.param("at", java.sql.Timestamp.from(NOW))
				.param("id", marketId)
				.update();
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<IdentityApi.Answer> write = CompletableFuture
			.supplyAsync(() -> this.api.raw().exchange(HttpMethod.PUT, pack(code) + "/items/SUPPORT_READY/evidence",
					body("lockVersion", 1, "outcome", "RECORDED", "reference", "EXAMPLE-2"), null, cellWide));
		awaitLockWait();
		release.countDown();
		goLive.get(10, TimeUnit.SECONDS);
		IdentityApi.Answer answer = write.get(20, TimeUnit.SECONDS);
		assertThat(answer.status()).as(answer.body()).isEqualTo(403);
	}

	// --- helpers ---

	private String newMarket() {
		String code = this.fixtures.unusedCode();
		String id = this.api
			.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code), this.superAdmin, 201)
			.string("id");
		this.created.add(UUID.fromString(id));
		return code;
	}

	/** A DRAFT market whose Market Pack is complete. */
	private String completeMarket() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		for (MarketPackItem item : MarketPackItem.values()) {
			if (item.kind() == MarketPackItem.Kind.EVIDENCE) {
				record(code, item.name(), body("outcome", "RECORDED", "reference", "EXAMPLE-" + item.name()), 200);
			}
		}
		this.fixtures.activeZone(marketId, NOW);
		MarketSetupFixtures.passOtherModulesChecks(marketId);
		// Support's SOS_RESPONDERS_ASSIGNED: someone in the market may answer an SOS.
		this.identity.staffUser("test-sos-responder-" + UuidV7.next(), List.of(code), "support.view-sos-alerts",
				"support.respond-to-sos");
		return code;
	}

	/** A PENDING request made by the owner account, as no operation can make one (fixture). */
	private UUID ownersOwnRequest(UUID marketId, String fingerprint) {
		UUID requestId = UuidV7.next();
		MarketScope.run(marketId, () -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("""
					insert into go_live_requests (id, market_id, status, requested_by, requested_at, pack_fingerprint,
					version, created_at, updated_at) values (:id, :m, 'PENDING', :owner, :at, :fp, 0, :at, :at)""")
				.param("id", requestId)
				.param("m", marketId)
				.param("owner", this.ownerId)
				.param("at", java.sql.Timestamp.from(NOW))
				.param("fp", fingerprint)
				.update();
			this.history.recordTransition(StatusChange.created("markets.go-live-request", requestId, marketId,
					com.homeservice.api.markets.GoLiveRequestView.Status.PENDING, "REQUEST",
					Actor.staff(this.ownerId.toString()), "test-fixture", null, NOW));
		}));
		return requestId;
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, Object>> listRequests(String query, String token) {
		return (List<Map<String, Object>>) this.api.call(HttpMethod.GET, LIST + query, LIST, null, token, 200)
			.json()
			.get("items");
	}

	private void withdrawRequest(String code, String requestId) {
		this.api.idempotent(HttpMethod.POST, requestPath(code, requestId) + "/withdrawal", WITHDRAWAL,
				body("lockVersion", 0, "reason", "Repeat the payout test"), this.superAdmin, 200);
	}

	private Map<String, Object> record(String code, String item, Map<String, Object> body, int status) {
		return this.api.call(HttpMethod.PUT, pack(code) + "/items/" + item + "/evidence", EVIDENCE, body,
				this.superAdmin, status).json();
	}

	private IdentityApi.Answer requestGoLive(String code, String token, int status) {
		return this.api.idempotent(HttpMethod.POST, MARKETS + "/" + code + "/go-live-requests", REQUESTS,
				body("note", "Every item done (example)"), token, status);
	}

	private IdentityApi.Answer decide(String code, String requestId, Map<String, Object> decision, String token,
			int status) {
		return this.api.idempotent(HttpMethod.POST, requestPath(code, requestId) + "/decision", DECISION, decision,
				token, status);
	}

	private static Map<String, Object> approve(int lockVersion, String fingerprint) {
		return body("lockVersion", lockVersion, "decision", "APPROVE", "reviewedFingerprint", fingerprint);
	}

	private static Map<String, Object> reject(int lockVersion) {
		return body("lockVersion", lockVersion, "decision", "REJECT", "reason", "Not yet (example)");
	}

	private String fingerprint(String code) {
		return this.api.call(HttpMethod.GET, pack(code), PACK, null, this.superAdmin, 200).string("fingerprint");
	}

	private List<String> actions(UUID marketId, String targetType, String targetId) {
		return MarketScope.call(marketId, () -> this.audit.entriesFor(marketId, targetType, targetId))
			.stream()
			.map(AuditEntry::action)
			.toList();
	}

	private String token(String... permissions) {
		return this.identity.staffToken(this.identity.staffUser("test-go-live-" + UuidV7.next(), List.of("ET"), permissions),
				NOW);
	}

	/** Polls PostgreSQL until a backend waits for a row lock on the markets table (deterministic). */
	private void awaitLockWait() throws InterruptedException {
		awaitLockWait("%markets%");
	}

	/** Polls PostgreSQL until a backend whose query matches {@code query} waits for a lock. */
	private void awaitLockWait(String query) throws InterruptedException {
		for (int i = 0; i < 200; i++) {
			long waiting = this.jdbc.sql("""
					select count(*) from pg_stat_activity
					where datname = current_database() and wait_event_type = 'Lock' and query ilike :query""")
				.param("query", query)
				.query(Long.class)
				.single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("No request waited for the market row");
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(20, TimeUnit.SECONDS)) {
				throw new AssertionError("Not released");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	private static String pack(String code) {
		return MARKETS + "/" + code + "/pack";
	}

	private static String requestPath(String code, String requestId) {
		return MARKETS + "/" + code + "/go-live-requests/" + requestId;
	}

	private static Map<String, Map<String, Object>> byCode(List<Map<String, Object>> items) {
		Map<String, Map<String, Object>> byCode = new java.util.LinkedHashMap<>();
		items.forEach(item -> byCode.put((String) item.get("code"), item));
		return byCode;
	}

	private static void assertProblem(Map<String, Object> problem, String type) {
		assertThat(problem).containsEntry("type", "urn:home-service:problem:" + type);
	}

	@SuppressWarnings("unchecked")
	private static void assertErrors(Map<String, Object> problem, String pointer, String code) {
		assertThat((List<Map<String, Object>>) problem.get("errors")).contains(Map.of("pointer", pointer, "code", code));
	}

}
