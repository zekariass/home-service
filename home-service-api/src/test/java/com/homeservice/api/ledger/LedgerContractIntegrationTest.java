package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerTestSupport.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.ledger.persistence.EarningHoldJdbcRepository;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The provider-earnings endpoints answer exactly as {@code contracts/openapi/modules/ledger.yaml}
 * says (status, media type, headers, and a body that matches the documented schema), and behave as
 * its file header says: a provider sees only their own earnings and statements (404 for anyone
 * else's), a staff hold stops the release at the end of the dispute window and releasing it
 * afterwards releases the earning, a reversal needs a second staff member (the maker gets 403) and
 * is refused for an earning IN_PAYOUT (409), and a CLOSED pay statement never changes. Every
 * documented example matches its schema too. Names and numbers are fake; amounts are illustrative.
 * Ledger rows are append-only: each test uses fresh providers.
 */
@IntegrationTest
class LedgerContractIntegrationTest {

	/** Saturday 10 March 2029, 10:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2029-03-10T07:00:00Z");

	/** Tuesday 20 February 2029, 13:00 in Addis Ababa: in the statement period before NOW's. */
	static final Instant FEBRUARY = Instant.parse("2029-02-20T10:00:00Z");

	static final String MY_EARNINGS = "/api/v1/provider/earnings";

	static final String MY_EARNING = MY_EARNINGS + "/{earningId}";

	static final String MY_BALANCES = "/api/v1/provider/earning-balances";

	static final String MY_STATEMENTS = "/api/v1/provider/pay-statements";

	static final String MY_STATEMENT = MY_STATEMENTS + "/{periodStart}";

	static final String EARNINGS = "/api/v1/admin/earnings";

	static final String EARNING = EARNINGS + "/{earningId}";

	static final String HOLD = EARNING + "/hold";

	static final String HOLD_RELEASE = HOLD + "/release";

	static final String REVERSAL = EARNING + "/reversal";

	static final String DECISION = REVERSAL + "/decision";

	static final String STATEMENTS = "/api/v1/admin/providers/{providerId}/pay-statements";

	static final String STATEMENT = STATEMENTS + "/{periodStart}";

	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	EarningsService earnings;

	@Autowired
	AuditLog auditLog;

	@Autowired
	Timers timers;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	private final OpenApiContract contract = OpenApiContract.load();

	private final List<UUID> providers = new ArrayList<>();

	IdentityTestData identity;

	IdentityApi api;

	UUID viewer;

	UUID holder;

	UUID maker;

	UUID checker;

	UUID unrelated;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.viewer = this.identity.staffUser("test-ledger-viewer-" + suffix(), List.of("ET"), "ledger.view-earnings");
		this.holder = this.identity.staffUser("test-ledger-holder-" + suffix(), List.of("ET"), "ledger.view-earnings",
				"ledger.hold-earnings");
		// The maker holds every permission, so only the maker-checker rule can refuse their decision.
		this.maker = this.identity.staffUser("test-ledger-maker-" + suffix(), List.of("ET"), "ledger.view-earnings",
				"ledger.reverse-earnings", "ledger.approve-earning-reversals");
		this.checker = this.identity.staffUser("test-ledger-checker-" + suffix(), List.of("ET"), "ledger.view-earnings",
				"ledger.approve-earning-reversals");
		this.unrelated = this.identity.staffUser("test-ledger-unrelated-" + suffix(), List.of("ET"),
				"billing.view-invoices");
		this.api = new IdentityApi(this.port);
	}

	@AfterEach
	void tearDown() {
		for (UUID provider : this.providers) {
			this.jdbc.sql("DELETE FROM providers WHERE id = :id").param("id", provider).update();
		}
		this.identity.reset();
		this.clock.useSystemTime();
	}

	// --- Providers: their own earnings, balances and statements only ---

	@Test
	void aProviderSeesOnlyTheirOwnEarningsBalancesAndStatements() {
		UUID provider = provider();
		UUID other = provider();
		this.clock.fixAt(FEBRUARY);
		EarningView visit = record(provider, FEBRUARY, Money.of("180.00", "ETB"), Money.of("40.00", "ETB"));
		EarningView small = record(provider, FEBRUARY.plusSeconds(60), Money.of("100.00", "ETB"), null);
		EarningView theirs = record(other, FEBRUARY, Money.of("300.00", "ETB"), null);
		this.clock.fixAt(NOW);
		String token = providerToken(provider);
		String otherToken = providerToken(other);
		String staff = staffToken(this.viewer);

		Map<String, Object> list = call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS, null, token, 200);
		assertThat(ids(list)).containsExactly(small.id().toString(), visit.id().toString());
		Map<String, Object> page = call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS + "?status=AVAILABLE&limit=1", null,
				token, 200);
		assertThat(ids(page)).containsExactly(small.id().toString());
		assertThat(ids(call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS + "?limit=1&cursor=" + page.get("nextCursor"), null,
				token, 200))).containsExactly(visit.id().toString());
		call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS + "?cursor=not-a-cursor", null, token, 400);
		call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS + "?limit=0", null, token, 400);
		call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS, null, staff, 403);
		call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS, null, null, 401);
		assertThat(ids(call(HttpMethod.GET, MY_EARNINGS, MY_EARNINGS, null, otherToken, 200)))
			.containsExactly(theirs.id().toString());

		Map<String, Object> mine = call(HttpMethod.GET, MY_EARNING, MY_EARNINGS + "/" + visit.id(), null, token, 200);
		assertThat(mine).containsEntry("status", "AVAILABLE")
			.containsEntry("gross", etb("220.00"))
			.containsEntry("net", etb("220.00"))
			.containsEntry("onHold", false)
			.doesNotContainKey("availableAt");
		assertThat(mine.get("lines")).isEqualTo(List.of(
				Map.of("kind", "PAY", "payRuleType", "HOURLY_RATE", "ruleId", "standard-hourly", "paidMinutes", 180,
						"amount", etb("180.00")),
				Map.of("kind", "PAY", "payRuleType", "ALLOWANCE", "ruleId", "transport", "amount", etb("40.00"))));
		// Another provider's earning, or one that does not exist: 404, never 403.
		call(HttpMethod.GET, MY_EARNING, MY_EARNINGS + "/" + theirs.id(), null, token, 404);
		call(HttpMethod.GET, MY_EARNING, MY_EARNINGS + "/" + UuidV7.next(), null, token, 404);

		Map<String, Object> balances = call(HttpMethod.GET, MY_BALANCES, MY_BALANCES, null, token, 200);
		assertThat(balances.get("items")).isEqualTo(List.of(Map.of("currency", "ETB", "pending", etb("0.00"),
				"available", etb("320.00"), "inPayout", etb("0.00"), "tips", etb("0.00"), "paid", etb("0.00"))));

		// February's statement is CLOSED: a reversal recorded in March appears in March's, with a
		// negative amount, and February's stays exactly as it was.
		String february = MY_STATEMENTS + "/2029-02-01";
		Map<String, Object> closed = call(HttpMethod.GET, MY_STATEMENT, february, null, token, 200);
		assertThat(closed).containsEntry("status", "CLOSED")
			.containsEntry("periodEnd", "2029-02-28")
			.containsEntry("currency", "ETB")
			.containsEntry("totals", Map.of("gross", etb("320.00"), "withheld", etb("0.00"), "reversed", etb("0.00"),
					"tips", etb("0.00"), "net", etb("320.00")));
		assertThat((List<?>) closed.get("lines")).hasSize(2);
		reverse(small, "Test reversal of a duplicate");
		assertThat(call(HttpMethod.GET, MY_STATEMENT, february, null, token, 200)).isEqualTo(closed);
		Map<String, Object> march = call(HttpMethod.GET, MY_STATEMENT, MY_STATEMENTS + "/2029-03-01", null, token, 200);
		assertThat(march).containsEntry("status", "OPEN")
			.containsEntry("totals", Map.of("gross", etb("0.00"), "withheld", etb("0.00"), "reversed", etb("-100.00"),
					"tips", etb("0.00"), "net", etb("-100.00")));
		assertThat((List<?>) march.get("lines")).singleElement()
			.satisfies(line -> assertThat(map(line)).containsEntry("kind", "EARNING_REVERSED")
				.containsEntry("amount", etb("-100.00"))
				.containsEntry("earningId", small.id().toString()));
		Map<String, Object> statements = call(HttpMethod.GET, MY_STATEMENTS, MY_STATEMENTS, null, token, 200);
		assertThat((List<?>) statements.get("items")).extracting(item -> map(item).get("periodStart"))
			.containsExactly("2029-03-01", "2029-02-01");
		Map<String, Object> first = call(HttpMethod.GET, MY_STATEMENTS, MY_STATEMENTS + "?limit=1", null, token, 200);
		assertThat((List<?>) call(HttpMethod.GET, MY_STATEMENTS,
				MY_STATEMENTS + "?limit=1&cursor=" + first.get("nextCursor"), null, token, 200)
			.get("items")).extracting(item -> map(item).get("periodStart")).containsExactly("2029-02-01");
		// A date that starts no period, and a period with nothing for the provider: 404.
		call(HttpMethod.GET, MY_STATEMENT, MY_STATEMENTS + "/2029-02-02", null, token, 404);
		call(HttpMethod.GET, MY_STATEMENT, MY_STATEMENTS + "/2029-01-01", null, token, 404);
		// The other provider's February statement lists only their own earning.
		Map<String, Object> theirStatement = call(HttpMethod.GET, MY_STATEMENT, february, null, otherToken, 200);
		assertThat(theirStatement.toString()).contains(theirs.id().toString())
			.doesNotContain(visit.id().toString())
			.doesNotContain(small.id().toString());
		call(HttpMethod.GET, MY_STATEMENTS, MY_STATEMENTS, null, staff, 403);

		// Staff read the same statements with ledger.view-earnings.
		String admin = "/api/v1/admin/providers/" + provider + "/pay-statements";
		assertThat(call(HttpMethod.GET, STATEMENT, admin + "/2029-02-01", null, staff, 200)).isEqualTo(closed);
		call(HttpMethod.GET, STATEMENTS, admin, null, staff, 200);
		call(HttpMethod.GET, STATEMENTS, admin, null, staffToken(this.unrelated), 403);
		call(HttpMethod.GET, STATEMENTS, "/api/v1/admin/providers/" + UuidV7.next() + "/pay-statements", null, staff,
				404);
		call(HttpMethod.GET, STATEMENT, "/api/v1/admin/providers/" + UuidV7.next() + "/pay-statements/2029-02-01", null,
				staff, 404);
		call(HttpMethod.GET, STATEMENTS, admin, null, token, 403);
	}

	/**
	 * A market with a withholding rate (a test value, not a business rule), through a service built
	 * directly with that setting: a reversal's line is minus the net pay and gives the withholding
	 * back (minus the withheld amount), so the statement's net is zero.
	 */
	@Test
	void aStatementWithWithholdingShowsAReversalAsMinusTheNet() {
		LedgerProperties withholding = new LedgerProperties(Map.of(ETHIOPIA,
				new LedgerProperties.Market(new BigDecimal("0.02"), RoundingMode.HALF_UP, null, null)));
		EarningsService service = new EarningsService(this.context.getBean(EarningJdbcRepository.class),
				this.context.getBean(EarningHoldJdbcRepository.class), this.context.getBean(LedgerJdbcRepository.class),
				this.context.getBean(LedgerPoster.class), withholding, this.context.getBean(CurrencyDefinitions.class),
				this.context.getBean(StatusHistory.class), this.auditLog, this.timers, this.context, this.clock);
		UUID provider = provider();
		this.clock.fixAt(FEBRUARY);
		EarningView earning = LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> service.recordEarning(new NewEarning("test:" + UuidV7.next(), provider,
						LedgerReference.of("assignment.assignment", UuidV7.next()), "pay-rule-v1",
						Money.of("1000.00", "ETB"), FEBRUARY), Actor.system("test-pay-rules"), "test"));
		assertThat(earning.withheld()).isEqualTo(Money.of("20.00", "ETB"));
		this.clock.fixAt(FEBRUARY.plus(Duration.ofHours(1)));
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> service.apply(earning.id(),
				EarningEvent.REVERSE, Actor.system("test-dispute-settlement"), "test", "Test reversal"));
		this.clock.fixAt(NOW);

		Map<String, Object> statement = call(HttpMethod.GET, STATEMENT,
				"/api/v1/admin/providers/" + provider + "/pay-statements/2029-02-01", null, staffToken(this.viewer), 200);

		assertThat(statement).containsEntry("totals", Map.of("gross", etb("1000.00"), "withheld", etb("20.00"),
				"reversed", etb("-980.00"), "tips", etb("0.00"), "net", etb("0.00")));
		assertThat((List<?>) statement.get("lines")).extracting(line -> map(line).get("kind"))
			.containsExactly("EARNING", "EARNING_REVERSED");
		assertThat(map(((List<?>) statement.get("lines")).get(0))).containsEntry("amount", etb("980.00"))
			.containsEntry("gross", etb("1000.00"))
			.containsEntry("withheld", etb("20.00"));
		assertThat(map(((List<?>) statement.get("lines")).get(1))).containsEntry("amount", etb("-980.00"))
			.containsEntry("withheld", etb("-20.00"))
			.doesNotContainKey("gross");
	}

	// --- Staff: the hold, its release, and the reversal with a second approver ---

	@Test
	void aStaffHoldStopsTheReleaseUntilItIsReleased() {
		UUID provider = provider();
		EarningView earning = inEthiopia(() -> this.earnings.recordEarning(new NewEarning("test:" + UuidV7.next(),
				provider, LedgerReference.of("assignment.assignment", UuidV7.next()), "pay-rule-v1",
				Money.of("250.00", "ETB"), NOW), Actor.system("test-pay-rules"), "test"));
		String path = EARNINGS + "/" + earning.id();

		Map<String, Object> pending = call(HttpMethod.GET, EARNING, path, null, staffToken(this.viewer), 200);
		assertThat(pending).containsEntry("status", "PENDING")
			.containsEntry("availableAt", NOW.plus(Duration.ofDays(3)).toString())
			.containsEntry("holds", List.of())
			.doesNotContainKey("reversal");
		long version = ((Number) pending.get("lockVersion")).longValue();
		String holder = staffToken(this.holder);
		call(HttpMethod.POST, HOLD, path + "/hold", Map.of("lockVersion", version, "reason", "Test dispute"),
				staffToken(this.viewer), 403);
		call(HttpMethod.POST, HOLD, path + "/hold", Map.of("lockVersion", version + 1, "reason", "Test dispute"), holder,
				409);
		call(HttpMethod.POST, HOLD, path + "/hold", Map.of("lockVersion", version, "reason", "   "), holder, 422);
		call(HttpMethod.POST, HOLD, path + "/hold", Map.of("lockVersion", version), holder, 400);
		assertThat(this.api
			.exchange(HttpMethod.POST, path + "/hold", Map.of("lockVersion", version, "reason", "Test dispute"), null,
					holder)
			.status()).isEqualTo(400);
		call(HttpMethod.POST, HOLD, EARNINGS + "/" + UuidV7.next() + "/hold",
				Map.of("lockVersion", 0, "reason", "Test dispute"), holder, 404);
		Map<String, Object> held = call(HttpMethod.POST, HOLD, path + "/hold",
				Map.of("lockVersion", version, "reason", "Test dispute"), holder, 200);
		assertThat(((Number) held.get("lockVersion")).longValue()).isEqualTo(version + 1);
		assertThat((List<?>) held.get("holds")).singleElement()
			.satisfies(hold -> assertThat(map(hold)).containsEntry("kind", "STAFF")
				.containsEntry("reason", "Test dispute")
				.containsEntry("placedBy", this.holder.toString()));
		call(HttpMethod.POST, HOLD, path + "/hold", Map.of("lockVersion", version + 1, "reason", "Again"), holder, 409);
		Map<String, Object> listed = call(HttpMethod.GET, EARNINGS, EARNINGS + "?providerId=" + provider + "&onHold=true",
				null, staffToken(this.viewer), 200);
		assertThat((List<?>) listed.get("items")).singleElement()
			.satisfies(item -> assertThat(map(item)).containsEntry("onHold", true)
				.containsEntry("reversalWaiting", false));
		assertThat((List<?>) call(HttpMethod.GET, EARNINGS, EARNINGS + "?providerId=" + provider + "&onHold=false",
				null, staffToken(this.viewer), 200)
			.get("items")).isEmpty();
		call(HttpMethod.GET, EARNINGS, EARNINGS + "?cursor=not-a-cursor", null, staffToken(this.viewer), 400);
		call(HttpMethod.GET, EARNINGS, EARNINGS, null, staffToken(this.unrelated), 403);

		// The window ends: the release timer fires, and the hold keeps the earning PENDING.
		this.clock.fixAt(NOW.plus(Duration.ofDays(3)).plusSeconds(1));
		awaitReleaseTimerFired(earning);
		assertThat(statusOf(earning)).isEqualTo(EarningStatus.PENDING);

		holder = staffToken(this.holder);
		Map<String, Object> released = call(HttpMethod.POST, HOLD_RELEASE, path + "/hold/release",
				Map.of("lockVersion", version + 1, "note", "Test dispute settled"), holder, 200);
		assertThat(released).containsEntry("status", "AVAILABLE").containsEntry("holds", List.of());
		assertThat(((Number) released.get("lockVersion")).longValue()).isEqualTo(version + 3);
		call(HttpMethod.POST, HOLD_RELEASE, path + "/hold/release", Map.of("lockVersion", version + 3), holder, 409);
	}

	@Test
	void aReversalNeedsASecondStaffMemberAndIsRefusedInAPayout() {
		UUID provider = provider();
		EarningView earning = record(provider, NOW, Money.of("120.00", "ETB"), null);
		String path = EARNINGS + "/" + earning.id();
		String maker = staffToken(this.maker);
		String checker = staffToken(this.checker);
		long version = earning.version();

		call(HttpMethod.POST, REVERSAL, path + "/reversal", Map.of("lockVersion", version, "reason", "Test duplicate"),
				staffToken(this.holder), 403);
		call(HttpMethod.POST, REVERSAL, path + "/reversal", Map.of("lockVersion", version, "reason", " "), maker, 422);
		Map<String, Object> requested = call(HttpMethod.POST, REVERSAL, path + "/reversal",
				Map.of("lockVersion", version, "reason", "Test duplicate"), maker, 200);
		assertThat(requested).containsEntry("status", "AVAILABLE");
		assertThat(map(requested.get("reversal"))).containsEntry("status", "PENDING_APPROVAL")
			.containsEntry("reason", "Test duplicate")
			.containsEntry("requestedBy", this.maker.toString())
			.doesNotContainKey("approvalId");
		long waiting = ((Number) requested.get("lockVersion")).longValue();
		assertThat(waiting).isEqualTo(version + 1);
		call(HttpMethod.POST, REVERSAL, path + "/reversal", Map.of("lockVersion", waiting, "reason", "Again"), maker,
				409);

		Map<String, Object> approve = Map.of("lockVersion", waiting, "decision", "APPROVE");
		// The maker never decides their own request, whatever they hold.
		call(HttpMethod.POST, DECISION, path + "/reversal/decision", approve, maker, 403);
		call(HttpMethod.POST, DECISION, path + "/reversal/decision", approve, staffToken(this.viewer), 403);
		call(HttpMethod.POST, DECISION, path + "/reversal/decision", Map.of("lockVersion", waiting, "decision", "REJECT"),
				checker, 422);
		call(HttpMethod.POST, DECISION, path + "/reversal/decision",
				Map.of("lockVersion", waiting - 1, "decision", "APPROVE"), checker, 409);
		Map<String, Object> reversed = call(HttpMethod.POST, DECISION, path + "/reversal/decision", approve, checker,
				200);
		assertThat(reversed).containsEntry("status", "REVERSED");
		assertThat(map(reversed.get("reversal"))).containsEntry("status", "APPROVED")
			.containsEntry("decidedBy", this.checker.toString());
		call(HttpMethod.POST, DECISION, path + "/reversal/decision",
				Map.of("lockVersion", reversed.get("lockVersion"), "decision", "APPROVE"), checker, 409);
		List<AuditEntry> audit = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, EarningTransitions.RECORD_TYPE, earning.id().toString()));
		assertThat(audit).extracting(AuditEntry::action)
			.containsExactly("ledger.earning.reversal-requested", "ledger.earning.reversed");
		// IDs and codes only: the maker's reason stays on the request.
		assertThat(audit).allSatisfy(entry -> assertThat(entry.details()).doesNotContain("Test duplicate")
			.doesNotContain("120.00"));
		String provided = call(HttpMethod.GET, MY_EARNING, MY_EARNINGS + "/" + earning.id(), null,
				providerToken(provider), 200)
			.toString();
		assertThat(provided).contains("reversedAt").doesNotContain("Test duplicate");

		// An earning in a payout is neither reversed nor held here (Q4, Q8).
		EarningView inPayout = record(provider, NOW, Money.of("80.00", "ETB"), null);
		EarningView moved = inEthiopia(() -> this.earnings.apply(inPayout.id(), EarningEvent.ADD_TO_PAYOUT,
				Actor.system("test-payout-batch"), "test", null)).earning();
		call(HttpMethod.POST, REVERSAL, EARNINGS + "/" + moved.id() + "/reversal",
				Map.of("lockVersion", moved.version(), "reason", "Test duplicate"), maker, 409);
		call(HttpMethod.POST, HOLD, EARNINGS + "/" + moved.id() + "/hold",
				Map.of("lockVersion", moved.version(), "reason", "Test dispute"), staffToken(this.holder), 409);
	}

	@TestFactory
	Stream<DynamicTest> documentedExamplesMatchTheirSchemas() {
		List<DynamicTest> tests = new ArrayList<>();
		this.contract.pathItems().forEach((path, item) -> {
			if (!path.startsWith("/api/v1/provider/earning") && !path.startsWith(MY_STATEMENTS)
					&& !path.startsWith(EARNINGS) && !path.startsWith("/api/v1/admin/providers/{providerId}/pay-")) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (!Set.of("get", "post", "put", "patch", "delete").contains(method)) {
					continue;
				}
				assertThat(OpenApiContract.isPlanned(item.child(method))).as(method + " " + path + " is implemented")
					.isFalse();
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
		assertThat(tests).hasSizeGreaterThan(10);
		return tests.stream();
	}

	// --- Helpers ---

	/**
	 * An earning of the provider completed at {@code completedAt}, released at the end of its
	 * window (its release timer cancelled, so only the test moves it), with the clock back where it
	 * was.
	 */
	private EarningView record(UUID provider, Instant completedAt, Money pay, @Nullable Money allowance) {
		Instant now = this.clock.instant();
		UUID assignment = UuidV7.next();
		List<EarningPayLine> lines = new ArrayList<>();
		lines.add(new EarningPayLine("standard-hourly", PayRuleType.HOURLY_RATE, pay, 180));
		Money gross = pay;
		if (allowance != null) {
			lines.add(new EarningPayLine("transport", PayRuleType.ALLOWANCE, allowance, null));
			gross = gross.plus(allowance);
		}
		NewEarning earning = new NewEarning("test:" + UuidV7.next(), provider,
				LedgerReference.of("assignment.assignment", assignment), "pay-rule-v1", gross, completedAt,
				UuidV7.next(), assignment, lines);
		EarningView recorded = inEthiopia(
				() -> this.earnings.recordEarning(earning, Actor.system("test-pay-rules"), "test"));
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.timers.cancel(TimerTarget.of(EarningTransitions.RECORD_TYPE, recorded.id()),
						EarningsService.RELEASE_ACTION));
		this.clock.fixAt(recorded.availableAt());
		EarningView released = inEthiopia(() -> this.earnings.apply(recorded.id(), EarningEvent.RELEASE,
				Actor.system("test-release"), "test", null)).earning();
		this.clock.fixAt(now);
		return released;
	}

	/** Reverses the earning through the maker and the checker, as Admin does. */
	private void reverse(EarningView earning, String reason) {
		String path = EARNINGS + "/" + earning.id();
		long version = ((Number) call(HttpMethod.GET, EARNING, path, null, staffToken(this.viewer), 200)
			.get("lockVersion")).longValue();
		call(HttpMethod.POST, REVERSAL, path + "/reversal", Map.of("lockVersion", version, "reason", reason),
				staffToken(this.maker), 200);
		call(HttpMethod.POST, DECISION, path + "/reversal/decision",
				Map.of("lockVersion", version + 1, "decision", "APPROVE"), staffToken(this.checker), 200);
	}

	private void awaitReleaseTimerFired(EarningView earning) {
		await().atMost(Duration.ofSeconds(30))
			.until(() -> inEthiopia(() -> this.timers
				.findByTarget(TimerTarget.of(EarningTransitions.RECORD_TYPE, earning.id()))
				.stream()
				.noneMatch(timer -> timer.status() == com.homeservice.api.shared.timers.TimerStatus.SCHEDULED)));
	}

	private EarningStatus statusOf(EarningView earning) {
		return inEthiopia(() -> this.earnings.getEarning(earning.id())).status();
	}

	/** A provider record in Ethiopia, linked to a provider account when the provider signs in. */
	private UUID provider() {
		UUID id = UuidV7.next();
		int n = SEQUENCE.incrementAndGet() % 10_000;
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into providers (id, market_id, reference, status, status_changed_at, application_channel, full_name,
				    first_name, phone_number, languages, applied_category_codes, created_by_type, version, created_at,
				    updated_at)
				values (:id, :market, :reference, 'ACTIVE', :now, 'WALK_IN', 'Test Provider', 'Test', :phone, '{am}',
				    '{cleaning}', 'SYSTEM', 0, :now, :now)""")
			.param("id", id)
			.param("market", ETHIOPIA)
			.param("reference", String.format("PL-%07d", ThreadLocalRandom.current().nextInt(10_000_000)))
			.param("phone", phone(n))
			.param("now", now)
			.update();
		this.providers.add(id);
		return id;
	}

	/** Signs in a provider account with the record's fake phone number and links it to the record. */
	private String providerToken(UUID providerId) {
		String phone = this.jdbc.sql("SELECT phone_number FROM providers WHERE id = :id")
			.param("id", providerId)
			.query(String.class)
			.single();
		IdentityApi.Answer challenge = this.api.requestCode(phone, "PROVIDER");
		assertThat(challenge.status()).as(challenge.body()).isLessThan(300);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-ledger");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		String token = signedIn.string("accessToken");
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", UUID.fromString((String) this.api.me(token).json().get("id")))
			.param("id", providerId)
			.update();
		return token;
	}

	/** A staff token issued now, so a test that moves the clock on still has a valid one. */
	private String staffToken(UUID staffUser) {
		return this.identity.staffToken(staffUser, this.clock.instant());
	}

	/** A fake Ethiopian mobile number, never a real person's. */
	private static String phone(int n) {
		return "+25190077" + String.format("%04d", n);
	}

	private static Map<String, String> etb(String amount) {
		return Map.of("amount", amount, "currency", "ETB");
	}

	private static List<Object> ids(Map<String, Object> page) {
		return ((List<?>) page.get("items")).stream().map(item -> (Object) map(item).get("id")).toList();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> map(@Nullable Object value) {
		return (Map<String, Object>) java.util.Objects.requireNonNull(value);
	}

	/** A short unique suffix: role codes are at most 64 characters. */
	private static String suffix() {
		return UuidV7.next().toString().substring(24);
	}

	private static <T> T inEthiopia(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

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

	private Map<String, Object> call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, Map.of());
		assertThat(answer.status()).as("%s %s: %s", method, path, answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.mediaTypes()).as("%s %s media type", method, path).containsExactly(answer.contentType());
		assertThat(documented.headers()).as("%s %s headers", method, path)
			.allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header).isNotNull());
		assertThat(this.contract.violations(answer.parsed(), documented.schema(answer.contentType())))
			.as("%s %s %s body", method, path, status)
			.isEmpty();
		return answer.json();
	}

}
