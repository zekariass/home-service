package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerTestSupport.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.markets.SettingsText;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Payouts through the API (ledger.yaml PAYOUTS), answering as the contract says (status, media
 * type, headers, body schema), with the acceptance criteria of P1.F2: a batch cannot be exported or
 * paid without a second approver, the maker cannot approve it, a FAILED result returns the earnings
 * to AVAILABLE, a PAID result pays once, a re-export is refused after a result, the uploader cannot
 * be the exporter, the cooling-off keeps a new method out of a batch, a formula-like name is
 * refused, and the full account number never appears anywhere but the bank file. Names and numbers
 * are fake; amounts are illustrative.
 * <p>
 * Earnings, ledger entries, StatusHistory and the AuditLog are append-only, so each test uses fresh
 * providers and deletes only the payout rows it created (with the providers, whose methods no
 * later batch can then find).
 */
@IntegrationTest
class PayoutsIntegrationTest {

	/** Saturday 10 March 2029, 10:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2029-03-10T07:00:00Z");

	static final Instant FEBRUARY = Instant.parse("2029-02-20T10:00:00Z");

	static final String BANK_FILE_CHANNEL = "test-bank-file";

	static final String WALLET_CHANNEL = "test-wallet";

	static final String DISABLED_CHANNEL = "test-disabled";

	static final String CHANNELS = "/api/v1/provider/payout-channels";

	static final String MY_METHODS = "/api/v1/provider/payout-methods";

	static final String MY_PAYOUTS = "/api/v1/provider/payouts";

	static final String MY_STATEMENT = "/api/v1/provider/pay-statements/{periodStart}";

	static final String MY_BALANCES = "/api/v1/provider/earning-balances";

	static final String BATCHES = "/api/v1/admin/payout-batches";

	static final String BATCH = BATCHES + "/{batchId}";

	static final String ITEMS = BATCH + "/items";

	static final String DECISION = BATCH + "/decision";

	static final String CANCELLATION = BATCH + "/cancellation";

	static final String BANK_FILE = BATCH + "/bank-file";

	static final String BANK_RESULTS = BATCH + "/bank-results";

	static final String PROVIDER_METHODS = "/api/v1/admin/providers/{providerId}/payout-methods";

	static final String[] ALL_PERMISSIONS = { "ledger.view-payouts", "ledger.create-payout-batches",
			"ledger.approve-payout-batches", "ledger.pay-payout-batches" };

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
	LedgerService ledger;

	@Autowired
	PayoutBatchService batches;

	@Autowired
	AuditLog auditLog;

	@Autowired
	StatusHistory statusHistory;

	@Autowired
	Timers timers;

	@Autowired
	ConfigVersions versions;

	@Autowired
	@Qualifier("marketsPayoutsConfigType")
	ConfigType payoutsType;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	private final OpenApiContract contract = OpenApiContract.load();

	private final List<UUID> providers = new ArrayList<>();

	/** Every JSON body the API answered, to prove no full account number is in any of them. */
	private final List<String> bodies = new ArrayList<>();

	IdentityTestData identity;

	IdentityApi api;

	/** Every payout permission, so only the separation of duties can refuse them. */
	UUID maker;

	UUID checker;

	UUID exporter;

	UUID uploader;

	@BeforeEach
	void setUp() {
		publishPayoutChannels();
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.maker = this.identity.staffUser("test-payout-maker-" + suffix(), List.of("ET"), ALL_PERMISSIONS);
		this.checker = this.identity.staffUser("test-payout-checker-" + suffix(), List.of("ET"), ALL_PERMISSIONS);
		this.exporter = this.identity.staffUser("test-payout-exporter-" + suffix(), List.of("ET"), ALL_PERMISSIONS);
		this.uploader = this.identity.staffUser("test-payout-uploader-" + suffix(), List.of("ET"), ALL_PERMISSIONS);
		this.api = new IdentityApi(this.port);
	}

	@AfterEach
	void tearDown() {
		for (UUID provider : this.providers) {
			List<UUID> items = this.jdbc.sql("SELECT id FROM ledger_payout_items WHERE provider_id = :p")
				.param("p", provider)
				.query(UUID.class)
				.list();
			List<UUID> batchIds = this.jdbc.sql("SELECT DISTINCT batch_id FROM ledger_payout_items WHERE provider_id = :p")
				.param("p", provider)
				.query(UUID.class)
				.list();
			for (UUID item : items) {
				this.jdbc.sql("DELETE FROM ledger_payout_item_tips WHERE item_id = :i").param("i", item).update();
				this.jdbc.sql("DELETE FROM ledger_payout_item_earnings WHERE item_id = :i").param("i", item).update();
			}
			this.jdbc.sql("DELETE FROM ledger_payout_items WHERE provider_id = :p").param("p", provider).update();
			for (UUID batch : batchIds) {
				if (this.jdbc.sql("SELECT count(*) FROM ledger_payout_items WHERE batch_id = :b")
					.param("b", batch)
					.query(Long.class)
					.single() == 0) {
					this.jdbc.sql("DELETE FROM ledger_idempotency_keys WHERE record_id = :b").param("b", batch).update();
					this.jdbc.sql("DELETE FROM ledger_payout_batches WHERE id = :b").param("b", batch).update();
				}
			}
			this.jdbc.sql("""
					DELETE FROM ledger_idempotency_keys
					WHERE record_id IN (SELECT id FROM ledger_payout_methods WHERE provider_id = :p)""")
				.param("p", provider)
				.update();
			this.jdbc.sql("DELETE FROM ledger_payout_methods WHERE provider_id = :p").param("p", provider).update();
			this.jdbc.sql("DELETE FROM providers WHERE id = :id").param("id", provider).update();
		}
		this.identity.reset();
		this.clock.useSystemTime();
	}

	// --- The bank-file channel, start to end ---

	@Test
	@SuppressWarnings("unchecked")
	void aBankFileBatchIsPaidOnlyAfterASecondApproverAndEachDutyIsSeparate() {
		Signed first = signedProvider();
		Signed second = signedProvider();
		Signed late = signedProvider();
		EarningView firstVisit = record(first.providerId(), FEBRUARY, "300.00");
		EarningView firstOther = record(first.providerId(), FEBRUARY.plusSeconds(60), "200.00");
		EarningView secondVisit = record(second.providerId(), FEBRUARY, "150.00");
		EarningView lateVisit = record(late.providerId(), FEBRUARY, "120.00");
		UUID tipShare = UuidV7.next();
		inEthiopia(() -> this.ledger.recordTip(LedgerReference.of("fulfilment.tip-share", tipShare),
				first.providerId(), Money.of("25.00", "ETB"), Actor.system("test-tips")));

		// Methods added four days ago have passed the cooling-off (ILLUSTRATIVE P3D); one added
		// yesterday has not, so that provider is left out and their earning stays AVAILABLE.
		String firstNumber = accountNumber();
		String secondNumber = accountNumber();
		String lateNumber = accountNumber();
		this.clock.fixAt(NOW.minus(Duration.ofDays(4)));
		Map<String, Object> firstMethod = addMethod(signIn(first), BANK_FILE_CHANNEL, "Example Provider One",
				firstNumber, 201);
		assertThat(firstMethod).containsEntry("status", "ACTIVE")
			.containsEntry("accountNumberEnding", firstNumber.substring(firstNumber.length() - 4))
			.containsEntry("usableFrom", NOW.minus(Duration.ofDays(1)).toString())
			.doesNotContainKey("accountNumber");
		addMethod(signIn(second), BANK_FILE_CHANNEL, "Example Provider Two", secondNumber, 201);
		this.clock.fixAt(NOW.minus(Duration.ofDays(1)));
		addMethod(signIn(late), BANK_FILE_CHANNEL, "Example Provider Three", lateNumber, 201);
		this.clock.fixAt(NOW);
		// One sign-in per provider and moment: identity allows one code per phone a minute.
		String firstToken = signIn(first);

		String maker = staffToken(this.maker);
		String checker = staffToken(this.checker);
		String exporter = staffToken(this.exporter);
		String uploader = staffToken(this.uploader);

		call(HttpMethod.POST, BATCHES, BATCHES, Map.of("channelCode", BANK_FILE_CHANNEL, "periodEnd", "2029-03-11"),
				maker, Map.of("Idempotency-Key", key()), 422);
		Map<String, Object> batch = createBatch(maker, BANK_FILE_CHANNEL, "2029-03-10", key(), 201);
		String batchPath = BATCHES + "/" + batch.get("id");
		assertThat(batch).containsEntry("status", "PENDING_APPROVAL")
			.containsEntry("channelKind", "BANK_FILE")
			.containsEntry("itemCount", 2)
			.containsEntry("total", etb("675.00"))
			.containsEntry("createdBy", this.maker.toString())
			.containsEntry("lockVersion", 0);
		assertThat(statusOf(firstVisit)).isEqualTo(EarningStatus.IN_PAYOUT);
		assertThat(statusOf(lateVisit)).isEqualTo(EarningStatus.AVAILABLE);
		Map<String, Object> items = call(HttpMethod.GET, ITEMS, batchPath + "/items", null, checker, 200);
		Map<String, Object> firstItem = itemOf(items, first.providerId());
		assertThat(firstItem).containsEntry("amount", etb("525.00"))
			.containsEntry("earnings", etb("500.00"))
			.containsEntry("tips", etb("25.00"))
			.containsEntry("accountName", "Example Provider One")
			.containsEntry("tipShareIds", List.of(tipShare.toString()));
		assertThat((List<Object>) firstItem.get("earningIds")).containsExactlyInAnyOrder(firstVisit.id().toString(),
				firstOther.id().toString());
		assertThat(map(firstItem.get("destination"))).containsEntry("channelCode", BANK_FILE_CHANNEL)
			.containsEntry("accountNumberEnding", firstNumber.substring(firstNumber.length() - 4));
		// A provider does not see an item of a batch that waits for approval.
		assertThat((List<?>) call(HttpMethod.GET, MY_PAYOUTS, MY_PAYOUTS, null, firstToken, 200).get("items"))
			.isEmpty();

		// No export before approval; the maker cannot approve; a rejection needs a note.
		assertThat(call(HttpMethod.POST, BANK_FILE, batchPath + "/bank-file", Map.of("lockVersion", 0), exporter, 409))
			.containsEntry("type", PayoutStateConflictException.TYPE);
		call(HttpMethod.POST, DECISION, batchPath + "/decision", Map.of("lockVersion", 0, "decision", "APPROVE"),
				maker, 403);
		call(HttpMethod.POST, DECISION, batchPath + "/decision", Map.of("lockVersion", 0, "decision", "REJECT"),
				checker, 422);
		call(HttpMethod.POST, DECISION, batchPath + "/decision", Map.of("lockVersion", 7, "decision", "APPROVE"),
				checker, 409);
		Map<String, Object> approved = call(HttpMethod.POST, DECISION, batchPath + "/decision",
				Map.of("lockVersion", 0, "decision", "APPROVE"), checker, 200);
		assertThat(approved).containsEntry("status", "APPROVED")
			.containsEntry("decidedBy", this.checker.toString())
			.containsEntry("lockVersion", 1);
		call(HttpMethod.POST, DECISION, batchPath + "/decision", Map.of("lockVersion", 1, "decision", "APPROVE"),
				checker, 409);

		// The maker never exports; the first export starts the batch and sends every item.
		call(HttpMethod.POST, BANK_FILE, batchPath + "/bank-file", Map.of("lockVersion", 1), maker, 403);
		IdentityApi.Answer file = export(batchPath, 1, exporter, 200);
		assertThat(file.headers().getCacheControl()).isEqualTo("no-store");
		assertThat(file.headers().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
		assertThat(file.headers().getFirst("Content-Disposition"))
			.isEqualTo("attachment; filename=\"" + batch.get("reference") + ".csv\"");
		assertThat(file.contentType()).isEqualToIgnoringCase("text/csv;charset=UTF-8");
		String secondReference = (String) itemOf(items, second.providerId()).get("reference");
		String firstReference = (String) firstItem.get("reference");
		assertThat(file.body()).startsWith(BankFileFormat.FILE_HEADER + "\r\n")
			.contains(batch.get("reference") + "," + firstReference + ",Example Provider One," + firstNumber
					+ ",,525.00,ETB\r\n")
			.contains(batch.get("reference") + "," + secondReference + ",Example Provider Two," + secondNumber
					+ ",,150.00,ETB\r\n")
			.doesNotContain(lateNumber);
		Map<String, Object> processing = call(HttpMethod.GET, BATCH, batchPath, null, checker, 200);
		assertThat(processing).containsEntry("status", "PROCESSING")
			.containsEntry("exportedBy", this.exporter.toString())
			.containsEntry("lockVersion", 2);
		// A re-export, for a lost download, only by the exporter, gives the same file.
		call(HttpMethod.POST, BANK_FILE, batchPath + "/bank-file", Map.of("lockVersion", 2), uploader, 403);
		assertThat(export(batchPath, 2, exporter, 200).body()).isEqualTo(file.body());
		// No cancellation once the file exists.
		call(HttpMethod.POST, CANCELLATION, batchPath + "/cancellation", Map.of("lockVersion", 2, "note", "Test"),
				checker, 409);

		// The exporter never uploads the result; a PENDING-free, partial result is applied at once.
		String paidFirst = BankFileFormat.RESULT_HEADER + "\n" + firstReference + ",PAID,BANK-REF-0001,\n";
		call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results",
				Map.of("lockVersion", 2, "content", paidFirst), exporter, 403);
		assertThat(call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results",
				Map.of("lockVersion", 2, "content", "not,a,result\n"), uploader, 422).get("errors"))
			.isEqualTo(List.of(Map.of("pointer", "/content", "code", "unreadable_file")));
		Map<String, Object> partly = call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results",
				Map.of("lockVersion", 2, "content", paidFirst), uploader, 200);
		assertThat(partly).containsEntry("status", "PROCESSING")
			.containsEntry("paidItemCount", 1)
			.containsEntry("paid", etb("525.00"))
			.containsEntry("resultsUploadedBy", this.uploader.toString())
			.containsEntry("lockVersion", 3);
		assertThat(statusOf(firstVisit)).isEqualTo(EarningStatus.PAID);
		assertThat(statusOf(firstOther)).isEqualTo(EarningStatus.PAID);
		// The same file again changes nothing: paid once, one earning-paid posting per earning.
		call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results", Map.of("lockVersion", 3, "content", paidFirst),
				uploader, 200);
		assertThat(inEthiopia(() -> this.earnings.postingsOf(firstVisit.id())))
			.filteredOn(posting -> posting.postingRule().equals("earning-paid"))
			.hasSize(1);
		assertThat(this.jdbc.sql("""
				SELECT count(*) FROM ledger_transactions
				WHERE market_id = :m AND posting_rule = 'tip-paid-out' AND reference_id = :item""")
			.param("m", ETHIOPIA)
			.param("item", UUID.fromString((String) firstItem.get("id")))
			.query(Long.class)
			.single()).isEqualTo(1);
		// Once a result is applied, no re-export: a new file could pay an item twice.
		call(HttpMethod.POST, BANK_FILE, batchPath + "/bank-file", Map.of("lockVersion", 4), exporter, 409);
		// A different outcome for a final item is refused as a whole.
		assertThat(call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results",
				Map.of("lockVersion", 4, "content",
						BankFileFormat.RESULT_HEADER + "\n" + firstReference + ",FAILED,,REJECTED\n" + secondReference
								+ ",PAID,,\n"),
				uploader, 422).get("errors"))
			.isEqualTo(List.of(Map.of("pointer", "/content", "code", "outcome_conflict")));
		assertThat(statusOf(secondVisit)).isEqualTo(EarningStatus.IN_PAYOUT);

		// A FAILED result returns the earnings to AVAILABLE; the last final item completes the batch.
		Map<String, Object> completed = call(HttpMethod.POST, BANK_RESULTS, batchPath + "/bank-results",
				Map.of("lockVersion", 4, "content",
						BankFileFormat.RESULT_HEADER + "\n" + secondReference + ",FAILED,,DESTINATION_INVALID\n"),
				uploader, 200);
		assertThat(completed).containsEntry("status", "COMPLETED")
			.containsEntry("failedItemCount", 1)
			.containsEntry("failed", etb("150.00"));
		assertThat(statusOf(secondVisit)).isEqualTo(EarningStatus.AVAILABLE);

		// The provider sees their payout, its balance and the PAYOUT line of the statement.
		Map<String, Object> payouts = call(HttpMethod.GET, MY_PAYOUTS, MY_PAYOUTS, null, firstToken, 200);
		assertThat((List<?>) payouts.get("items")).singleElement()
			.satisfies(payout -> assertThat(map(payout)).containsEntry("status", "PAID")
				.containsEntry("amount", etb("525.00"))
				.doesNotContainKey("accountName"));
		assertThat((List<?>) call(HttpMethod.GET, MY_PAYOUTS, MY_PAYOUTS + "?status=FAILED", null, firstToken, 200)
			.get("items")).isEmpty();
		assertThat(call(HttpMethod.GET, MY_BALANCES, MY_BALANCES, null, firstToken, 200).get("items"))
			.isEqualTo(List.of(Map.of("currency", "ETB", "pending", etb("0.00"), "available", etb("0.00"),
					"inPayout", etb("0.00"), "tips", etb("0.00"), "paid", etb("525.00"))));
		Map<String, Object> march = call(HttpMethod.GET, MY_STATEMENT, "/api/v1/provider/pay-statements/2029-03-01",
				null, firstToken, 200);
		// The earnings and the tip were recorded in March; the PAYOUT line is not part of the net.
		assertThat(map(march.get("totals"))).containsEntry("gross", etb("500.00"))
			.containsEntry("tips", etb("25.00"))
			.containsEntry("net", etb("525.00"));
		assertThat((List<?>) march.get("lines")).filteredOn(line -> "PAYOUT".equals(map(line).get("kind")))
			.singleElement()
			.satisfies(line -> assertThat(map(line)).containsEntry("amount", etb("525.00"))
				.containsEntry("payoutItemId", firstItem.get("id")));
		Map<String, Object> failedPayout = map(((List<?>) call(HttpMethod.GET, MY_PAYOUTS, MY_PAYOUTS, null,
				signIn(second), 200).get("items")).getFirst());
		assertThat(failedPayout).containsEntry("status", "FAILED").containsEntry("failureCode", "DESTINATION_INVALID");

		// The full account numbers never leave the bank file: not in any answer, the audit log or the
		// status history.
		List<String> records = new ArrayList<>();
		records.add(inEthiopia(() -> this.auditLog.entriesFor(ETHIOPIA, PayoutBatchTransitions.RECORD_TYPE,
				(String) batch.get("id"))).toString());
		records.add(inEthiopia(() -> this.statusHistory.timeline(ETHIOPIA, PayoutBatchTransitions.RECORD_TYPE,
				UUID.fromString((String) batch.get("id")))).toString());
		for (Object item : (List<?>) items.get("items")) {
			records.add(inEthiopia(() -> this.statusHistory.timeline(ETHIOPIA, PayoutItemTransitions.RECORD_TYPE,
					UUID.fromString((String) map(item).get("id")))).toString());
		}
		records.add(inEthiopia(() -> this.statusHistory.timeline(ETHIOPIA, PayoutMethodTransitions.RECORD_TYPE,
				UUID.fromString((String) firstMethod.get("id")))).toString());
		assertThat(records.getFirst()).contains("ledger.payout-batch.exported", BankFileFormat.sha256(file.body()));
		for (String number : List.of(firstNumber, secondNumber, lateNumber)) {
			assertThat(records).noneMatch(record -> record.contains(number));
			assertThat(this.bodies).noneMatch(body -> body.contains(number));
			assertThat(records).noneMatch(record -> record.contains("Example Provider"));
		}
	}

	// --- The checker rejects; staff cancel ---

	@Test
	void aRejectedOrCancelledBatchReturnsItsEarningsToAvailable() {
		Signed provider = signedProvider();
		EarningView visit = record(provider.providerId(), FEBRUARY, "300.00");
		this.clock.fixAt(NOW.minus(Duration.ofDays(4)));
		addMethod(signIn(provider), BANK_FILE_CHANNEL, "Example Provider", accountNumber(), 201);
		this.clock.fixAt(NOW);
		String maker = staffToken(this.maker);
		String checker = staffToken(this.checker);

		Map<String, Object> first = createBatch(maker, BANK_FILE_CHANNEL, "2029-03-10", key(), 201);
		String firstPath = BATCHES + "/" + first.get("id");
		Map<String, Object> rejected = call(HttpMethod.POST, DECISION, firstPath + "/decision",
				Map.of("lockVersion", 0, "decision", "REJECT", "note", "Test rejection"), checker, 200);
		assertThat(rejected).containsEntry("status", "REJECTED")
			.containsEntry("decisionNote", "Test rejection")
			.containsEntry("failedItemCount", 1);
		assertThat(statusOf(visit)).isEqualTo(EarningStatus.AVAILABLE);
		assertThat(map(((List<?>) call(HttpMethod.GET, ITEMS, firstPath + "/items", null, checker, 200).get("items"))
			.getFirst())).containsEntry("status", "CANCELLED");

		// The earning, AVAILABLE again, goes into the next batch; cancelled before export, it is
		// AVAILABLE again.
		Map<String, Object> second = createBatch(maker, BANK_FILE_CHANNEL, "2029-03-10", key(), 201);
		String secondPath = BATCHES + "/" + second.get("id");
		call(HttpMethod.POST, DECISION, secondPath + "/decision", Map.of("lockVersion", 0, "decision", "APPROVE"),
				checker, 200);
		call(HttpMethod.POST, CANCELLATION, secondPath + "/cancellation", Map.of("lockVersion", 1, "note", " "),
				checker, 422);
		Map<String, Object> cancelled = call(HttpMethod.POST, CANCELLATION, secondPath + "/cancellation",
				Map.of("lockVersion", 1, "note", "Test cancellation"), checker, 200);
		assertThat(cancelled).containsEntry("status", "CANCELLED").containsEntry("cancelledBy", this.checker.toString());
		assertThat(statusOf(visit)).isEqualTo(EarningStatus.AVAILABLE);
		call(HttpMethod.POST, BANK_FILE, secondPath + "/bank-file", Map.of("lockVersion", 2), staffToken(this.exporter),
				409);

		Map<String, Object> list = call(HttpMethod.GET, BATCHES, BATCHES + "?status=REJECTED&status=CANCELLED&limit=1",
				null, checker, 200);
		assertThat((List<?>) list.get("items")).hasSize(1);
		assertThat((List<?>) call(HttpMethod.GET, BATCHES, BATCHES + "?limit=1&cursor=" + list.get("nextCursor"), null,
				checker, 200).get("items")).hasSize(1);
		call(HttpMethod.GET, BATCH, BATCHES + "/" + UuidV7.next(), null, checker, 404);
	}

	@Test
	void aTransferChannelBatchIsApprovedAndStaysApproved() {
		Signed provider = signedProvider();
		record(provider.providerId(), FEBRUARY, "80.00");
		this.clock.fixAt(NOW.minus(Duration.ofDays(4)));
		addMethod(signIn(provider), WALLET_CHANNEL, "Example Provider", "+251900000000", 201);
		this.clock.fixAt(NOW);
		Map<String, Object> batch = createBatch(staffToken(this.maker), WALLET_CHANNEL, "2029-03-10", key(), 201);
		String path = BATCHES + "/" + batch.get("id");
		assertThat(call(HttpMethod.POST, DECISION, path + "/decision", Map.of("lockVersion", 0, "decision", "APPROVE"),
				staffToken(this.checker), 200)).containsEntry("status", "APPROVED");
		// No bank file and no cancellation for a transfer channel (its dispatch is P1.F2-2).
		call(HttpMethod.POST, BANK_FILE, path + "/bank-file", Map.of("lockVersion", 1), staffToken(this.exporter), 409);
		call(HttpMethod.POST, CANCELLATION, path + "/cancellation", Map.of("lockVersion", 1, "note", "Test"),
				staffToken(this.checker), 409);
	}

	// --- Payout methods ---

	@Test
	void addingAPayoutMethodNeedsAFreshStepUpAValidInputAndAnIdempotencyKey() {
		Signed provider = signedProvider();
		String token = signIn(provider);

		Map<String, Object> channels = call(HttpMethod.GET, CHANNELS, CHANNELS, null, token, 200);
		assertThat((List<?>) channels.get("items")).extracting(channel -> map(channel).get("code"))
			.contains(BANK_FILE_CHANNEL, WALLET_CHANNEL)
			.doesNotContain(DISABLED_CHANNEL);
		call(HttpMethod.GET, CHANNELS, CHANNELS, null, staffToken(this.maker), 403);

		// A formula-like name, a '+' off a mobile-money channel, a disabled channel: 422.
		for (String name : List.of("=HYPERLINK(\"http://example.invalid\")", "+Example", "-Example", "@Example",
				"\tExample")) {
			assertThat(call(HttpMethod.POST, MY_METHODS, MY_METHODS,
					methodBody(BANK_FILE_CHANNEL, name, accountNumber()), token, Map.of("Idempotency-Key", key()), 422)
				.get("errors")).isEqualTo(List.of(Map.of("pointer", "/accountName", "code", "invalid")));
		}
		assertThat(call(HttpMethod.POST, MY_METHODS, MY_METHODS, methodBody(BANK_FILE_CHANNEL, "Example", "+251900000000"),
				token, Map.of("Idempotency-Key", key()), 422).get("errors"))
			.isEqualTo(List.of(Map.of("pointer", "/accountNumber", "code", "invalid")));
		assertThat(call(HttpMethod.POST, MY_METHODS, MY_METHODS, methodBody(DISABLED_CHANNEL, "Example", accountNumber()),
				token, Map.of("Idempotency-Key", key()), 422).get("errors"))
			.isEqualTo(List.of(Map.of("pointer", "/channelCode", "code", "unknown_channel")));
		call(HttpMethod.POST, MY_METHODS, MY_METHODS, methodBody(BANK_FILE_CHANNEL, "Example", accountNumber()), token,
				Map.of(), 400);

		// A retry with the same key gets the first answer; the key with another input is refused.
		String number = accountNumber();
		String sameKey = key();
		Map<String, Object> added = addMethod(token, BANK_FILE_CHANNEL, "Example Provider", number, sameKey, 201);
		assertThat(addMethod(token, BANK_FILE_CHANNEL, "Example Provider", number, sameKey, 201)).isEqualTo(added);
		assertThat(addMethod(token, BANK_FILE_CHANNEL, "Example Provider", accountNumber(), sameKey, 422))
			.containsEntry("type", PayoutIdempotencyKeyReusedException.TYPE);

		// A second method replaces the first.
		Map<String, Object> replacement = addMethod(token, WALLET_CHANNEL, "Example Provider", "+251911111111", 201);
		Map<String, Object> list = call(HttpMethod.GET, MY_METHODS, MY_METHODS, null, token, 200);
		assertThat((List<?>) list.get("items")).extracting(method -> map(method).get("id") + " " + map(method).get("status"))
			.containsExactly(replacement.get("id") + " ACTIVE", added.get("id") + " REPLACED");
		assertThat(call(HttpMethod.GET, PROVIDER_METHODS, "/api/v1/admin/providers/" + provider.providerId()
				+ "/payout-methods", null, staffToken(this.maker), 200)).isEqualTo(list);
		call(HttpMethod.GET, PROVIDER_METHODS, "/api/v1/admin/providers/" + UuidV7.next() + "/payout-methods", null,
				staffToken(this.maker), 404);

		// Six minutes after signing in, the token is valid but the step-up is not fresh: 401.
		this.clock.fixAt(NOW.plus(Duration.ofMinutes(6)));
		assertThat(call(HttpMethod.POST, MY_METHODS, MY_METHODS, methodBody(BANK_FILE_CHANNEL, "Example", accountNumber()),
				token, Map.of("Idempotency-Key", key()), 401).get("type"))
			.isEqualTo("urn:home-service:problem:step-up-required");
		assertThat(this.bodies).noneMatch(body -> body.contains(number));
	}

	// --- Two makers at once ---

	/**
	 * A first maker's batch holds the provider's earnings; a second maker, who read them as
	 * AVAILABLE before the first committed, waits for their lock and is then refused: 409
	 * concurrent-change.
	 */
	@Test
	void twoMakersAtOnceCannotBothTakeAnEarning() throws Exception {
		Signed provider = signedProvider();
		record(provider.providerId(), FEBRUARY, "90.00");
		this.clock.fixAt(NOW.minus(Duration.ofDays(4)));
		addMethod(signIn(provider), BANK_FILE_CHANNEL, "Example Provider", accountNumber(), 201);
		this.clock.fixAt(NOW);

		CountDownLatch created = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		CompletableFuture<PayoutBatchView> firstMaker = CompletableFuture
			.supplyAsync(() -> MarketScope.call(ETHIOPIA, () -> new TransactionTemplate(this.transactionManager)
				.execute(status -> {
					PayoutBatchView batch = this.batches.create(this.maker, key(), BANK_FILE_CHANNEL,
							java.time.LocalDate.parse("2029-03-10"));
					created.countDown();
					awaitLatch(commit);
					return batch;
				})));
		assertThat(created.await(30, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<PayoutBatchView> secondMaker = CompletableFuture.supplyAsync(() -> inEthiopia(
				() -> this.batches.create(this.checker, key(), BANK_FILE_CHANNEL, java.time.LocalDate.parse("2029-03-10"))));
		await().atMost(Duration.ofSeconds(30))
			.until(() -> this.jdbc.sql("""
					SELECT count(*) FROM pg_stat_activity
					WHERE datname = current_database() AND wait_event_type = 'Lock'""").query(Long.class).single() > 0);
		commit.countDown();

		assertThat(firstMaker.get(30, TimeUnit.SECONDS).itemCount()).isEqualTo(1);
		assertThatThrownBy(() -> secondMaker.get(30, TimeUnit.SECONDS))
			.hasCauseInstanceOf(OptimisticLockingFailureException.class);
	}

	// --- The contract's examples ---

	@TestFactory
	Stream<DynamicTest> documentedExamplesMatchTheirSchemas() {
		List<DynamicTest> tests = new ArrayList<>();
		this.contract.pathItems().forEach((path, item) -> {
			if (!path.startsWith("/api/v1/provider/payout") && !path.startsWith(BATCHES)
					&& !path.equals(PROVIDER_METHODS)) {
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

	/** A provider record and its signed-in account. */
	record Signed(UUID providerId, String phone) {

	}

	/**
	 * Publishes the test channels in Ethiopia's {@code payouts} settings once, under the system
	 * clock so the version is active whenever a test fixes the clock later.
	 */
	private void publishPayoutChannels() {
		PayoutsSettings settings = new PayoutsSettings("payouts", List.of(
				new PayoutsSettings.PayoutChannel(BANK_FILE_CHANNEL, PayoutsSettings.Kind.BANK_FILE,
						List.of(new SettingsText("en", "Test bank file", false), new SettingsText("am", "የሙከራ ባንክ ፋይል", true)),
						"fake-bank-file", true, null),
				new PayoutsSettings.PayoutChannel(WALLET_CHANNEL, PayoutsSettings.Kind.MOBILE_MONEY,
						List.of(new SettingsText("en", "Test wallet", false), new SettingsText("am", "የሙከራ ቦርሳ", true)),
						"fake-payout", true, null),
				new PayoutsSettings.PayoutChannel(DISABLED_CHANNEL, PayoutsSettings.Kind.BANK_FILE,
						List.of(new SettingsText("en", "Test disabled", false), new SettingsText("am", "የተዘጋ", true)),
						"fake-bank-file", false, null)));
		ConfigContent content = ConfigContent.from(settings);
		inEthiopia(() -> {
			boolean published = this.versions.activeAt(this.payoutsType, "default", this.clock.instant())
				.map(ConfigVersion::content)
				.filter(active -> active.hash().equals(content.hash()))
				.isPresent();
			if (!published) {
				ConfigAction action = ConfigAction.by(Actor.system("test-payouts"), "test");
				ConfigVersion draft = this.versions.createDraft(this.payoutsType, "default", content,
						"Test payout channels", action);
				this.versions.publish(this.payoutsType, draft.id(), null, action);
			}
			return null;
		});
	}

	private Map<String, Object> createBatch(String token, String channel, String periodEnd, String key, int status) {
		return call(HttpMethod.POST, BATCHES, BATCHES, Map.of("channelCode", channel, "periodEnd", periodEnd), token,
				Map.of("Idempotency-Key", key), status);
	}

	private Map<String, Object> addMethod(String token, String channel, String name, String number, int status) {
		return addMethod(token, channel, name, number, key(), status);
	}

	private Map<String, Object> addMethod(String token, String channel, String name, String number, String key,
			int status) {
		return call(HttpMethod.POST, MY_METHODS, MY_METHODS, methodBody(channel, name, number), token,
				Map.of("Idempotency-Key", key), status);
	}

	private static Map<String, Object> methodBody(String channel, String name, String number) {
		return Map.of("channelCode", channel, "accountName", name, "accountNumber", number);
	}

	private IdentityApi.Answer export(String batchPath, long lockVersion, String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(HttpMethod.POST, batchPath + "/bank-file",
				Map.of("lockVersion", lockVersion), "ET", token, Map.of());
		assertThat(answer.status()).as(answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response("post", BANK_FILE, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header)
			.isNotNull());
		return answer;
	}

	private static Map<String, Object> itemOf(Map<String, Object> items, UUID providerId) {
		return ((List<?>) items.get("items")).stream()
			.map(PayoutsIntegrationTest::map)
			.filter(item -> providerId.toString().equals(item.get("providerId")))
			.findFirst()
			.orElseThrow();
	}

	private EarningView record(UUID provider, Instant completedAt, String pay) {
		Instant now = this.clock.instant();
		UUID assignment = UuidV7.next();
		Money amount = Money.of(pay, "ETB");
		NewEarning earning = new NewEarning("test:" + UuidV7.next(), provider,
				LedgerReference.of("assignment.assignment", assignment), "pay-rule-v1", amount, completedAt,
				UuidV7.next(), assignment,
				List.of(new EarningPayLine("standard-hourly", PayRuleType.HOURLY_RATE, amount, 180)));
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

	private EarningStatus statusOf(EarningView earning) {
		return inEthiopia(() -> this.earnings.getEarning(earning.id())).status();
	}

	/** A provider record in Ethiopia with a fake phone number. */
	private Signed signedProvider() {
		UUID id = UuidV7.next();
		String phone = "+25190088" + String.format("%04d", SEQUENCE.incrementAndGet() % 10_000);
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
			.param("phone", phone)
			.param("now", now)
			.update();
		this.providers.add(id);
		return new Signed(id, phone);
	}

	/** Signs the provider in now (a fresh step-up) and links the account to the record. */
	private String signIn(Signed provider) {
		IdentityApi.Answer challenge = this.api.requestCode(provider.phone(), "PROVIDER");
		assertThat(challenge.status()).as(challenge.body()).isLessThan(300);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-payouts");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		String token = signedIn.string("accessToken");
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", UUID.fromString((String) this.api.me(token).json().get("id")))
			.param("id", provider.providerId())
			.update();
		return token;
	}

	private String staffToken(UUID staffUser) {
		return this.identity.staffToken(staffUser, this.clock.instant());
	}

	/** A fake bank account number, twelve digits, never a real one. */
	private static String accountNumber() {
		return "9" + String.format("%011d", ThreadLocalRandom.current().nextLong(100_000_000_000L));
	}

	private static String key() {
		return "test-key-" + UuidV7.next();
	}

	private static Map<String, String> etb(String amount) {
		return Map.of("amount", amount, "currency", "ETB");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> map(@Nullable Object value) {
		return (Map<String, Object>) java.util.Objects.requireNonNull(value);
	}

	private static String suffix() {
		return UuidV7.next().toString().substring(24);
	}

	private static <T> T inEthiopia(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

	private static void awaitLatch(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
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
		return call(method, contractPath, path, body, token, Map.of(), status);
	}

	private Map<String, Object> call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, Map<String, String> headers, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, headers);
		this.bodies.add(answer.body());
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
