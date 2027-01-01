package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.fulfilment.FulfilmentTestData;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.MarketPackItem;
import com.homeservice.api.markets.MarketPackView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

import tools.jackson.databind.json.JsonMapper;

/**
 * Provider SOS alerts (support.yaml PROVIDER SOS; Plan P1.G3: "An SOS appears on the live board
 * within seconds and can't be dismissed without a recorded outcome") over HTTP, with every answer
 * checked against the contract. Fake IDs, phone numbers and coordinates only.
 */
@IntegrationTest
@RecordApplicationEvents
class SosAlertIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final UUID ETHIOPIA = FulfilmentTestData.ETHIOPIA;

	static final String RAISE = "/api/v1/provider/sos-alerts";

	static final String MINE = "/api/v1/provider/sos-alerts/{alertId}";

	static final String BOARD = "/api/v1/admin/sos-alerts";

	static final String ACK = "/api/v1/admin/sos-alerts/{alertId}/acknowledgement";

	static final String RESOLUTION = "/api/v1/admin/sos-alerts/{alertId}/resolution";

	static final String VIEW = "support.view-sos-alerts";

	static final String RESPOND = "support.respond-to-sos";

	static final String VIEW_VISITS = "fulfilment.view-visits";

	private static final AtomicInteger PHONES = new AtomicInteger();

	/** Fake coordinates, with more decimals than are kept. */
	private static final Map<String, Object> FIX = body("latitude", 0.000123456, "longitude", -0.000234567,
			"accuracyMetres", 12.4, "fixedAt", NOW.minusSeconds(10).toString());

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	SosAlertService service;

	@Autowired
	SosRespondersPackCheck packCheck;

	@Autowired
	AuditLog audit;

	@Autowired
	StatusHistory history;

	@Autowired
	Timers timers;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	ApplicationEvents events;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	FulfilmentTestData data;

	final List<UUID> accounts = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.data = new FulfilmentTestData(this.context);
	}

	@AfterEach
	void tearDown() {
		if (!this.accounts.isEmpty()) {
			Map<String, Object> ids = Map.of("ids", this.accounts);
			String alerts = "select id from sos_alerts where provider_account_id in (:ids)";
			this.jdbc.sql("delete from shared_timer where target_id in (" + alerts + ")").params(ids).update();
			this.jdbc.sql("delete from sos_location_reads where alert_id in (" + alerts + ")").params(ids).update();
			this.jdbc.sql("delete from sos_alerts where provider_account_id in (:ids)").params(ids).update();
			this.accounts.clear();
		}
		this.data.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void aRaiseIsOnTheBoardAtOnceWithItsRoundedLocationAndLeavesItOnlyWithAnOutcome() {
		Provider provider = provider();
		String responder = staffToken(VIEW, RESPOND);

		Map<String, Object> raised = call(HttpMethod.POST, RAISE, RAISE, body("location", FIX), null, provider.token(), 201);
		assertThat(raised).containsEntry("status", "OPEN").containsOnlyKeys("id", "status", "raisedAt");
		String alertId = (String) raised.get("id");

		// On the live board in the first poll after the raise committed, with the location rounded.
		Map<String, Object> board = call(HttpMethod.GET, BOARD, BOARD, null, "ET", responder, 200);
		assertThat(board).containsEntry("pollAfterSeconds", 5);
		Map<String, Object> listed = only((List<Map<String, Object>>) board.get("items"), alertId);
		assertThat(listed).containsEntry("providerId", provider.recordId().toString())
			.containsEntry("status", "OPEN")
			.containsEntry("escalated", false)
			.containsEntry("lockVersion", 0);
		Map<String, Object> location = (Map<String, Object>) listed.get("location");
		assertThat(new BigDecimal(location.get("latitude").toString())).isEqualByComparingTo("0.00012");
		assertThat(new BigDecimal(location.get("longitude").toString())).isEqualByComparingTo("-0.00023");
		assertThat(location).containsEntry("accuracyMetres", 12).containsEntry("stale", false);

		// A resolution without an outcome is refused, and the alert stays on the board.
		Map<String, Object> noOutcome = call(HttpMethod.POST, path(RESOLUTION, alertId), RESOLUTION,
				body("lockVersion", 0), "ET", responder, 422);
		assertThat(noOutcome.get("errors")).isEqualTo(List.of(body("pointer", "/outcome", "code", "required")));
		assertThat(ids(call(HttpMethod.GET, BOARD, BOARD, null, "ET", responder, 200))).contains(alertId);

		// Taken, then resolved with an outcome: the provider sees both, and the board no longer lists it.
		Map<String, Object> taken = call(HttpMethod.POST, path(ACK, alertId), ACK, body("lockVersion", 0), "ET",
				responder, 200);
		assertThat(taken).containsEntry("status", "ACKNOWLEDGED").containsKey("acknowledgedBy").containsKey("location");
		assertThat(call(HttpMethod.GET, path(MINE, alertId), MINE, null, null, provider.token(), 200))
			.containsEntry("status", "ACKNOWLEDGED")
			.containsKey("acknowledgedAt");
		call(HttpMethod.POST, path(ACK, alertId), ACK, body("lockVersion", 1), "ET", responder, 409);
		Map<String, Object> resolved = call(HttpMethod.POST, path(RESOLUTION, alertId), RESOLUTION,
				body("lockVersion", 1, "outcome", "PROVIDER_SAFE", "note", "Reached by phone"), "ET", responder, 200);
		assertThat(resolved).containsEntry("status", "RESOLVED")
			.containsEntry("outcome", "PROVIDER_SAFE")
			.containsEntry("resolutionNote", "Reached by phone")
			.containsEntry("locationRetainedUntil", NOW.plus(Duration.ofDays(30)).toString());
		assertThat(ids(call(HttpMethod.GET, BOARD, BOARD, null, "ET", responder, 200))).doesNotContain(alertId);
		assertThat(ids(call(HttpMethod.GET, BOARD + "?status=RESOLVED", BOARD, null, "ET", responder, 200)))
			.contains(alertId);
		Map<String, Object> again = call(HttpMethod.POST, path(RESOLUTION, alertId), RESOLUTION,
				body("lockVersion", 2, "outcome", "FALSE_ALARM"), "ET", responder, 409);
		assertThat(again).containsEntry("type", SosAlertStateConflictException.TYPE);
		assertThat(MarketScope.call(ETHIOPIA,
				() -> this.history.timeline(ETHIOPIA, SosAlertLifecycle.RECORD_TYPE, UUID.fromString(alertId))))
			.extracting(entry -> entry.newStatus() + "/" + entry.reason())
			.containsExactly("OPEN/null", "ACKNOWLEDGED/null", "RESOLVED/PROVIDER_SAFE");

		// The provider's next press raises a new alert.
		assertThat(call(HttpMethod.POST, RAISE, RAISE, null, null, provider.token(), 201).get("id")).isNotEqualTo(alertId);
	}

	@Test
	void aRaiseIsNeverRefusedForASuspendedProviderNoBodyABadFixOrAnUnreadableBody() {
		Provider provider = provider();
		this.jdbc.sql("update providers set status = 'SUSPENDED' where id = :id").param("id", provider.recordId()).update();

		Map<String, Object> first = call(HttpMethod.POST, RAISE, RAISE, null, null, provider.token(), 201);
		String alertId = (String) first.get("id");
		// While it is unresolved, every raise returns the same alert, whatever it holds.
		for (Object body : List.<Object>of(body(), body("location", body("latitude", 91, "longitude", 0)),
				body("location", body("latitude", 9, "longitude", 38, "accuracyMetres", -1)),
				body("location", body("longitude", 38)), body("occurrenceId", UuidV7.next().toString()),
				body("unknown", true, "location", body("latitude", "not a number")), "not an object")) {
			assertThat(call(HttpMethod.POST, RAISE, RAISE, body, null, provider.token(), 200)).containsEntry("id", alertId);
		}
		assertThat(rawRaise(provider.token(), MediaType.TEXT_PLAIN, "SOS")).isEqualTo(200);
		assertThat(rawRaise(provider.token(), MediaType.APPLICATION_JSON, "{not json")).isEqualTo(200);
		SosAlertView stored = staffView(alertId);
		assertThat(stored.location()).isNull();
		assertThat(stored.occurrenceId()).isNull();
		assertThat(stored.lastRaisedAt()).isEqualTo(NOW);

		// Only 401 and 403 refuse.
		call(HttpMethod.POST, RAISE, RAISE, null, null, null, 401);
		call(HttpMethod.POST, RAISE, RAISE, null, null, staffToken(VIEW, RESPOND), 403);
		call(HttpMethod.POST, RAISE, RAISE, null, null, accountToken("CUSTOMER"), 403);
	}

	@Test
	void anAccountWithoutAProviderRecordStillRaisesAndAVisitOfTheProviderIsKept() {
		String token = accountToken("PROVIDER");
		UUID account = me(token);
		Map<String, Object> raised = call(HttpMethod.POST, RAISE, RAISE, body("location", FIX), null, token, 201);
		assertThat(staffView((String) raised.get("id")).providerId()).isNull();

		Provider provider = provider();
		UUID occurrence = this.data.occurrence(UuidV7.next(), UuidV7.next(), NOW.plus(Duration.ofHours(1)),
				Duration.ofHours(2));
		this.data.team(occurrence, provider.recordId());
		Map<String, Object> atVisit = call(HttpMethod.POST, RAISE, RAISE, body("occurrenceId", occurrence.toString()),
				null, provider.token(), 201);
		assertThat(staffView((String) atVisit.get("id")).occurrenceId()).isEqualTo(occurrence);
		assertThat(account).isNotEqualTo(provider.accountId());
	}

	@Test
	void aNewerFixReplacesTheLocationAndAnOlderOneNeverMovesItBack() {
		Provider provider = provider();
		String alertId = (String) call(HttpMethod.POST, RAISE, RAISE, body("location", FIX), null, provider.token(), 201)
			.get("id");
		Map<String, Object> newer = body("latitude", 1.5, "longitude", 2.5, "fixedAt", NOW.toString());
		call(HttpMethod.POST, RAISE, RAISE, body("location", newer), null, provider.token(), 200);
		Map<String, Object> older = body("latitude", 3.5, "longitude", 4.5, "fixedAt", NOW.minusSeconds(60).toString());
		call(HttpMethod.POST, RAISE, RAISE, body("location", older), null, provider.token(), 200);
		SosAlertView.Location location = java.util.Objects.requireNonNull(staffView(alertId).location());
		assertThat(location.latitude()).isEqualByComparingTo("1.5");
		assertThat(location.fixedAt()).isEqualTo(NOW);
	}

	@Test
	void twoRaisesAtTheSameMomentGiveOneAlert() throws Exception {
		Provider provider = provider();
		for (int round = 0; round < 5; round++) {
			CountDownLatch start = new CountDownLatch(1);
			List<CompletableFuture<SosAlertView.Raised>> raises = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				raises.add(CompletableFuture.supplyAsync(() -> {
					await(start);
					return MarketScope.call(ETHIOPIA, () -> this.service.raise(provider.accountId(), null, null));
				}));
			}
			start.countDown();
			SosAlertView.Raised first = raises.get(0).get(20, TimeUnit.SECONDS);
			SosAlertView.Raised second = raises.get(1).get(20, TimeUnit.SECONDS);
			assertThat(first.alert().id()).isEqualTo(second.alert().id());
			assertThat(List.of(first.created(), second.created())).containsExactlyInAnyOrder(true, false);
			this.jdbc.sql("update sos_alerts set status = 'RESOLVED', resolved_at = :at, resolved_by = :by, "
					+ "outcome = 'FALSE_ALARM', location_retained_until = :at where provider_account_id = :account "
					+ "and status <> 'RESOLVED'")
				.param("at", java.sql.Timestamp.from(NOW))
				.param("by", UuidV7.next())
				.param("account", provider.accountId())
				.update();
		}
		assertThat(this.jdbc.sql("select count(*) from sos_alerts where provider_account_id = :account")
			.param("account", provider.accountId())
			.query(Long.class)
			.single()).isEqualTo(5);
	}

	@Test
	@SuppressWarnings("unchecked")
	void theLocationIsShownOnlyWithThePermissionAndTheBoardWithoutItIsTheSosActiveList() {
		Provider provider = provider();
		String alertId = (String) call(HttpMethod.POST, RAISE, RAISE, body("location", FIX), null, provider.token(), 201)
			.get("id");
		String boardOnly = staffToken(VIEW_VISITS);
		Map<String, Object> indicator = only(
				(List<Map<String, Object>>) call(HttpMethod.GET, BOARD, BOARD, null, "ET", boardOnly, 200).get("items"),
				alertId);
		assertThat(indicator).containsEntry("status", "OPEN").doesNotContainKeys("location", "resolutionNote");
		assertThat(locationReads(alertId)).isEmpty();

		call(HttpMethod.GET, BOARD, BOARD, null, "ET", staffToken(), 403);
		call(HttpMethod.GET, BOARD, BOARD, null, null, boardOnly, 400);
		call(HttpMethod.POST, path(ACK, alertId), ACK, body("lockVersion", 0), "ET", boardOnly, 403);
		call(HttpMethod.POST, path(ACK, alertId), ACK, body("lockVersion", 0), "ET", staffToken(VIEW), 403);
		call(HttpMethod.GET, BOARD, BOARD, null, null, provider.token(), 403);
		call(HttpMethod.POST, path(RESOLUTION, alertId), RESOLUTION, body("lockVersion", 0, "outcome", "FALSE_ALARM"),
				null, provider.token(), 403);
		assertThat(call(HttpMethod.GET, path(MINE, alertId), MINE, null, null, provider.token(), 200))
			.doesNotContainKeys("location", "outcome", "acknowledgedBy");
		call(HttpMethod.GET, path(MINE, alertId), MINE, null, null, provider().token(), 404);

		// With the permission: the location, and one audited read per staff user and alert per hour.
		UUID viewerId = this.identity.staffUser("test-sos-" + UuidV7.next(), List.of("ET"), VIEW);
		String viewer = this.identity.staffToken(viewerId, NOW);
		for (int i = 0; i < 3; i++) {
			assertThat(only((List<Map<String, Object>>) call(HttpMethod.GET, BOARD, BOARD, null, "ET", viewer, 200)
				.get("items"), alertId)).containsKey("location");
		}
		assertThat(locationReads(alertId)).hasSize(1).allSatisfy(entry -> {
			assertThat(entry.actor().id()).isEqualTo(viewerId.toString());
			assertThat(entry.details()).doesNotContain("0.0001").doesNotContain("latitude");
		});
		this.clock.advance(Duration.ofMinutes(61));
		call(HttpMethod.GET, BOARD, BOARD, null, "ET", this.identity.staffToken(viewerId, this.clock.instant()), 200);
		assertThat(locationReads(alertId)).hasSize(2);
	}

	@Test
	void anAlertStillOpenAtTheEscalationTimeIsFlaggedAndListedFirst() throws Exception {
		Provider late = provider();
		Provider early = provider();
		UUID earlyAlert = MarketScope.call(ETHIOPIA, () -> this.service.raise(early.accountId(), null, null)).alert().id();
		this.clock.advance(Duration.ofSeconds(30));
		UUID lateAlert = MarketScope.call(ETHIOPIA, () -> this.service.raise(late.accountId(), null, null)).alert().id();
		Timer escalation = timer(lateAlert, SosAlertService.ESCALATE_ACTION);
		assertThat(escalation.idempotencyKey()).isEqualTo("support.sos-escalation:" + lateAlert);
		assertThat(escalation.dueAt()).isEqualTo(NOW.plusSeconds(30).plus(Duration.ofMinutes(2)));

		// The early one is taken; the late one is still OPEN when its time comes.
		MarketScope.run(ETHIOPIA, () -> this.service.acknowledge(com.homeservice.api.shared.statemachine.Actor
			.staff(UuidV7.next().toString()), earlyAlert, 0));
		this.clock.advance(Duration.ofMinutes(3));
		fire(timer(earlyAlert, SosAlertService.ESCALATE_ACTION));
		fire(escalation);
		assertThat(staffView(lateAlert.toString()).escalated()).isTrue();
		assertThat(staffView(earlyAlert.toString()).escalated()).isFalse();
		List<UUID> order = MarketScope.call(ETHIOPIA,
				() -> this.service.list(com.homeservice.api.shared.statemachine.Actor.staff(UuidV7.next().toString()),
						false, List.of(), null, 100))
			.items()
			.stream()
			.map(SosAlertView::id)
			.filter(id -> id.equals(earlyAlert) || id.equals(lateAlert))
			.toList();
		assertThat(order).containsExactly(lateAlert, earlyAlert);
	}

	@Test
	void theLocationIsDeletedWhenItsRetentionEndsAndNeitherEventsNorTheAuditLogHoldIt() throws Exception {
		Provider provider = provider();
		SosAlertView.Fix fix = new SosAlertView.Fix(new BigDecimal("0.000123456"), new BigDecimal("-0.000234567"),
				new BigDecimal("12"), NOW);
		UUID alertId = MarketScope.call(ETHIOPIA, () -> this.service.raise(provider.accountId(), fix, null)).alert().id();
		assertThat(this.events.stream(SosAlertRaised.class)).singleElement().satisfies(raised -> {
			assertThat(raised.alertId()).isEqualTo(alertId);
			assertThat(raised.providerId()).isEqualTo(provider.recordId());
			assertThat(raised.toString()).doesNotContain("0.0001").doesNotContain("-0.0002");
		});
		com.homeservice.api.shared.statemachine.Actor staff = com.homeservice.api.shared.statemachine.Actor
			.staff(UuidV7.next().toString());
		MarketScope.run(ETHIOPIA, () -> this.service.resolve(staff, alertId, 0, SosOutcome.HELP_SENT, "A fake note", null));
		List<AuditEntry> entries = MarketScope.call(ETHIOPIA,
				() -> this.audit.entriesFor(ETHIOPIA, SosAlertLifecycle.RECORD_TYPE, alertId.toString()));
		assertThat(entries).extracting(AuditEntry::action)
			.containsExactly(SosAlertService.LOCATION_READ_ACTION, SosAlertService.RESOLVED_ACTION);
		assertThat(entries).allSatisfy(entry -> assertThat(entry.details()).doesNotContain("0.0001")
			.doesNotContain("0.0002")
			.doesNotContain("A fake note"));

		Timer purge = timer(alertId, SosAlertService.PURGE_LOCATION_ACTION);
		assertThat(purge.dueAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
		this.clock.advance(Duration.ofDays(29));
		fire(purge);
		assertThat(staffView(alertId.toString()).location()).isNotNull();
		this.clock.advance(Duration.ofDays(1));
		fire(purge);
		SosAlertView purged = staffView(alertId.toString());
		assertThat(purged.location()).isNull();
		assertThat(purged.locationDeletedAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
		assertThat(this.jdbc.sql("select accuracy_metres from sos_alerts where id = :id")
			.param("id", alertId)
			.query(Integer.class)
			.single()).isEqualTo(12);
	}

	@Test
	void theMarketPackItemFailsWithoutAnSosResponderAndPassesWithOne() {
		assertThat(pack()).containsExactly(MarketPackView.Failure.of("no_sos_responder"));
		this.identity.staffUser("test-sos-view-" + UuidV7.next(), List.of("ET"), VIEW);
		this.identity.staffUser("test-sos-respond-" + UuidV7.next(), List.of("ET"), RESPOND);
		this.identity.staffUser("test-sos-elsewhere-" + UuidV7.next(), List.of("UG"), VIEW, RESPOND);
		assertThat(pack()).containsExactly(MarketPackView.Failure.of("no_sos_responder"));
		this.identity.staffUser("test-sos-both-" + UuidV7.next(), List.of("ET"), VIEW, RESPOND);
		assertThat(pack()).isEmpty();
	}

	// --- helpers ---

	record Provider(UUID accountId, UUID recordId, String token) {

	}

	private Provider provider() {
		String token = accountToken("PROVIDER");
		UUID account = me(token);
		return new Provider(account, this.data.provider(account, "Sos"), token);
	}

	private String accountToken(String accountType) {
		String phone = "+25190079" + String.format("%04d", PHONES.incrementAndGet() % 10_000);
		IdentityApi.Answer challenge = this.api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-g31");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	private UUID me(String token) {
		UUID account = UUID.fromString((String) this.api.me(token).json().get("id"));
		this.accounts.add(account);
		return account;
	}

	private String staffToken(String... permissions) {
		UUID user = this.identity.staffUser("test-sos-" + UuidV7.next(), List.of("ET"), permissions);
		return this.identity.staffToken(user, this.clock.instant());
	}

	private List<MarketPackView.Failure> pack() {
		return MarketScope.call(ETHIOPIA, () -> this.transactions
			.execute(tx -> this.packCheck.evaluate(MarketPackItem.SOS_RESPONDERS_ASSIGNED, ETHIOPIA)));
	}

	private SosAlertView staffView(String alertId) {
		return MarketScope.call(ETHIOPIA, () -> this.service
			.list(com.homeservice.api.shared.statemachine.Actor.staff(UuidV7.next().toString()), false,
					List.of(SosAlertStatus.values()), null, 100)
			.items()
			.stream()
			.filter(alert -> alert.id().toString().equals(alertId))
			.findFirst()
			.map(alert -> withLocation(alert))
			.orElseThrow());
	}

	/** The stored location, read as a staff user with the permission would (no audit: a test read). */
	private SosAlertView withLocation(SosAlertView alert) {
		Map<String, Object> row = this.jdbc.sql("select latitude, longitude, fixed_at from sos_alerts where id = :id")
			.param("id", alert.id())
			.query()
			.singleRow();
		SosAlertView.Location location = (row.get("latitude") == null) ? null
				: new SosAlertView.Location((BigDecimal) row.get("latitude"), (BigDecimal) row.get("longitude"), null,
						((java.sql.Timestamp) row.get("fixed_at")).toInstant(), NOW, false);
		return new SosAlertView(alert.id(), alert.providerAccountId(), alert.providerId(), alert.occurrenceId(),
				alert.status(), alert.raisedAt(), alert.lastRaisedAt(), alert.escalated(), location,
				alert.locationRetainedUntil(), alert.locationDeletedAt(), alert.acknowledgedAt(), alert.acknowledgedBy(),
				alert.resolvedAt(), alert.resolvedBy(), alert.outcome(), alert.resolutionNote(), alert.caseId(),
				alert.lockVersion());
	}

	private List<AuditEntry> locationReads(String alertId) {
		return MarketScope.call(ETHIOPIA, () -> this.audit.entriesFor(ETHIOPIA, SosAlertLifecycle.RECORD_TYPE, alertId))
			.stream()
			.filter(entry -> entry.action().equals(SosAlertService.LOCATION_READ_ACTION))
			.toList();
	}

	private Timer timer(UUID alertId, String action) {
		return MarketScope.call(ETHIOPIA, () -> this.timers.findByTarget(TimerTarget.of(SosAlertLifecycle.RECORD_TYPE, alertId)))
			.stream()
			.filter(timer -> timer.action().equals(action))
			.findFirst()
			.orElseThrow();
	}

	/** Runs the timer's action as the scheduler would: in its market, inside a transaction. */
	private void fire(Timer timer) throws InterruptedException {
		for (int attempt = 1;; attempt++) {
			try {
				MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(tx -> {
					if (timer.action().equals(SosAlertService.ESCALATE_ACTION)) {
						this.service.escalate(timer.target().id());
					}
					else {
						this.service.purgeLocation(timer.target().id());
					}
				}));
				return;
			}
			catch (org.springframework.dao.PessimisticLockingFailureException busy) {
				// The background scheduler holds the row (the handler takes it NOWAIT): try again.
				if (attempt >= 20) {
					throw busy;
				}
				Thread.sleep(100);
			}
		}
	}

	private int rawRaise(String token, MediaType type, String content) {
		return RestClient.builder()
			.requestFactory(new JdkClientHttpRequestFactory())
			.baseUrl("http://localhost:" + this.port)
			.build()
			.post()
			.uri(RAISE)
			.headers(headers -> headers.setBearerAuth(token))
			.contentType(type)
			.body(content)
			.exchange((request, response) -> response.getStatusCode().value());
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String market, @Nullable String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		if (contractPath.startsWith(BOARD) && status == 200) {
			assertThat(answer.headers().getFirst("Cache-Control")).isEqualTo("no-store");
		}
		if (answer.body().isEmpty()) {
			return Map.of();
		}
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + path + ": " + answer.body())
			.isEmpty();
		return answer.json();
	}

	@SuppressWarnings("unchecked")
	private static List<String> ids(Map<String, Object> page) {
		return ((List<Map<String, Object>>) page.get("items")).stream().map(item -> (String) item.get("id")).toList();
	}

	private static Map<String, Object> only(List<Map<String, Object>> items, String id) {
		return items.stream().filter(item -> id.equals(item.get("id"))).findFirst().orElseThrow();
	}

	private static String path(String template, String alertId) {
		return template.replace("{alertId}", alertId);
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
