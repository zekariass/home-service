package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.function.Function;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Payment links against the real database and the fake gateway (Plan P1.D1, "a payment link can't be
 * reused for another invoice or after expiry"; contract billing.yaml, "PAYMENT-LINK TOKEN"). As the
 * contract narrows it: after expiry or revocation a link cannot start or show a payment; an attempt
 * started through it stays readable, status only, for {@code links.attempt-readable-after-end}.
 */
@IntegrationTest
class PaymentLinkIntegrationTest {

	static final Instant NOW = Instant.parse("2029-06-04T07:00:00Z");

	static final UUID STAFF_USER = UUID.fromString("01a2a257-0000-7000-8000-00000000d1d1");

	static final String CLIENT = "192.0.2.10";

	static final String PHONE = "+251900000401";

	@LocalServerPort
	int port;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	CheckoutService checkout;

	@Autowired
	PaymentLinkService links;

	@Autowired
	AuditLog audit;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	TestClock clock;

	@Autowired
	PaymentProperties properties;

	@Autowired
	PaymentReminderNotices reminders;

	@Autowired
	ProcessedEvents processed;

	@Autowired
	NotificationService notifications;

	@Autowired
	TransactionTemplate transactions;

	BillingFixtures billing;

	PaymentFixtures fixtures;

	@Nullable AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		CheckoutIntegrationTest.clearRateLimits(this.redis);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aLinkOpensAndPaysOnlyItsOwnInvoice() {
		InvoiceView invoice = invoice("1250.00");
		InvoiceView other = invoice("800.00");
		Link link = create(invoice, "key-0000000000001001");
		AttemptProgressView elsewhere = startSignedIn(other, "key-0000000000001002", CARD, "800.00");

		PaymentLinkCheckoutView opened = inLink(link, access -> this.links.checkout(access));
		assertThat(opened.checkout().invoice().id()).isEqualTo(invoice.id());
		assertThat(opened.checkout().state()).isEqualTo(CheckoutState.PAYABLE);
		assertThat(opened.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
		assertThat(this.links.resolve(link.token(), CLIENT).marketId()).isEqualTo(ETHIOPIA);

		// An attempt of another invoice is unknown to the link, whatever is asked about it.
		assertThatThrownBy(() -> inLink(link, access -> this.links.attempt(access, elsewhere.attempt().id())))
			.isInstanceOf(PaymentLinkNotFoundException.class);
		assertThatThrownBy(() -> inLink(link, access -> this.links.recordReturn(access, elsewhere.attempt().id())))
			.isInstanceOf(PaymentLinkNotFoundException.class);

		AttemptProgressView started = inLink(link, access -> this.links.startAttempt(access, "key-0000000000001003",
				new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, false)));
		assertThat(this.fixtures.attemptNow(started.attempt().id()).intentId())
			.isIn(inEthiopia(() -> this.payments.openIntentFor(invoice.id())).map(PaymentIntentView::id).orElseThrow());
		assertThat(started.attempt().checkoutUrl()).isNotNull();
		assertThat(started.attempt().channel()).isEqualTo(PaymentAttemptChannel.PAYMENT_LINK);
		// The link's attempt is recorded with the link channel as its source, and the link on the attempt.
		assertThat(this.jdbc.sql("SELECT source FROM status_history WHERE record_id = :id")
			.param("id", started.attempt().id())
			.query(String.class)
			.list()).contains("payment-link");
		assertThat(this.jdbc.sql("SELECT payment_link_id FROM payment_attempts WHERE id = :id")
			.param("id", started.attempt().id())
			.query(UUID.class)
			.single()).isEqualTo(link.id());

		assertThatThrownBy(() -> this.links.resolve(PaymentLinkService.newToken(), CLIENT))
			.isInstanceOf(PaymentLinkNotFoundException.class);
	}

	@Test
	void aLinkCannotStartOrShowAPaymentAfterItExpires() {
		InvoiceView invoice = invoice("1250.00");
		Link link = create(invoice, "key-0000000000001101");
		AttemptProgressView throughLink = inLink(link, access -> this.links.startAttempt(access, "key-0000000000001102",
				new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, false)));
		AttemptProgressView signedIn = inEthiopia(() -> this.checkout.startAttempt(invoice.id(), PAYER,
				"key-0000000000001103", new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, true)));

		// While the link is active: its own attempt in full, the payer's own without its checkout URL.
		assertThat(inLink(link, access -> this.links.attempt(access, throughLink.attempt().id())).attempt().checkoutUrl())
			.isNotNull();
		assertThat(inLink(link, access -> this.links.attempt(access, signedIn.attempt().id())).attempt().checkoutUrl())
			.isNull();
		assertThat(inLink(link, access -> this.links.checkout(access)).checkout().attempts())
			.filteredOn(attempt -> attempt.id().equals(signedIn.attempt().id()))
			.singleElement()
			.satisfies(attempt -> assertThat(attempt.checkoutUrl()).isNull());

		Instant expiry = NOW.plus(Duration.ofHours(72));
		this.clock.fixAt(expiry);
		CheckoutIntegrationTest.clearRateLimits(this.redis);

		assertThatThrownBy(() -> inLink(link, access -> this.links.checkout(access)))
			.isInstanceOf(PaymentLinkExpiredException.class);
		assertThatThrownBy(() -> inLink(link, access -> this.links.startAttempt(access, "key-0000000000001104",
				new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, true))))
			.isInstanceOf(PaymentLinkExpiredException.class);
		assertThatThrownBy(() -> inLink(link, access -> this.links.attempt(access, signedIn.attempt().id())))
			.isInstanceOf(PaymentLinkExpiredException.class);
		// The link's own attempt: status only, so a payment under way never shows as expired.
		AttemptProgressView statusOnly = inLink(link, access -> this.links.attempt(access, throughLink.attempt().id()));
		assertThat(statusOnly.attempt().status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(statusOnly.attempt().checkoutUrl()).isNull();
		assertThat(statusOnly.attempt().phoneNumberMasked()).isNull();
		assertThat(inLink(link, access -> this.links.recordReturn(access, throughLink.attempt().id())).attempt().id())
			.isEqualTo(throughLink.attempt().id());

		this.clock.fixAt(expiry.plus(Duration.ofHours(24)));
		assertThatThrownBy(() -> inLink(link, access -> this.links.attempt(access, throughLink.attempt().id())))
			.isInstanceOf(PaymentLinkExpiredException.class);

		// The expiry timer then records it.
		inEthiopia(() -> this.links.expire(link.id()));
		assertThat(inEthiopia(() -> this.links.linksOf(invoice.id()))).singleElement()
			.satisfies(view -> assertThat(view.status()).isEqualTo(PaymentLinkStatus.EXPIRED));
	}

	@Test
	void aRevokedLinkIsGoneAndItsCreationAndRevocationAreAudited() {
		InvoiceView invoice = invoice("1250.00");
		Link link = create(invoice, "key-0000000000001201");
		PaymentLinkView view = inEthiopia(() -> this.links.linksOf(invoice.id())).getFirst();
		assertThat(view.origin()).isEqualTo(PaymentLinkOrigin.STAFF);
		assertThat(view.createdByStaffUserId()).isEqualTo(STAFF_USER);

		assertThatThrownBy(() -> inEthiopia(() -> this.links.revoke(link.id(), view.version() + 1,
				PaymentLinkRevocationReason.SENT_TO_WRONG_RECIPIENT, STAFF_USER)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		PaymentLinkView revoked = inEthiopia(() -> this.links.revoke(link.id(), view.version(),
				PaymentLinkRevocationReason.SENT_TO_WRONG_RECIPIENT, STAFF_USER));

		assertThat(revoked.status()).isEqualTo(PaymentLinkStatus.REVOKED);
		assertThat(revoked.revocationReason()).isEqualTo(PaymentLinkRevocationReason.SENT_TO_WRONG_RECIPIENT);
		assertThat(revoked.revokedAt()).isEqualTo(NOW);
		assertThatThrownBy(() -> inLink(link, access -> this.links.checkout(access)))
			.isInstanceOf(PaymentLinkExpiredException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.links.revoke(link.id(), revoked.version(),
				PaymentLinkRevocationReason.OTHER, STAFF_USER)))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.STATE_CONFLICT));

		List<AuditEntry> entries = inEthiopia(
				() -> this.audit.entriesFor(ETHIOPIA, PaymentRecords.PAYMENT_LINK, link.id().toString()));
		assertThat(entries).extracting(AuditEntry::action)
			.containsExactly("billing.payment-link.created", "billing.payment-link.revoked");
		assertThat(entries).allSatisfy(entry -> assertThat(entry.details()).doesNotContain(link.token())
			.contains(invoice.id().toString()));
	}

	@Test
	void theTokenIsKeptOnlyAsAKeyedHashAndTheUrlOnlyInTheFirstAnswer() {
		InvoiceView invoice = invoice("1250.00");
		Link link = create(invoice, "key-0000000000001301");
		assertThat(link.token()).matches(PaymentLinkService.TOKEN).hasSize(43);

		String row = this.jdbc.sql("SELECT row_to_json(l)::text FROM payment_links l WHERE id = :id")
			.param("id", link.id())
			.query(String.class)
			.single();
		assertThat(row).doesNotContain(link.token());
		byte[] stored = this.jdbc.sql("SELECT token_hash FROM payment_links WHERE id = :id")
			.param("id", link.id())
			.query(byte[].class)
			.single();
		assertThat(stored).hasSize(32).isNotEqualTo(sha256(link.token()));
		for (String table : List.of("status_history", "audit_log", "shared_timer", "payment_idempotency_keys")) {
			assertThat(this.jdbc.sql("SELECT count(*) FROM " + table + " t WHERE row_to_json(t)::text LIKE :token")
				.param("token", "%" + link.token() + "%")
				.query(Long.class)
				.single()).as(table).isZero();
		}

		// The same Idempotency-Key: the same link, without its URL; for another invoice: refused.
		CreatedPaymentLink replay = inEthiopia(() -> this.links.create(invoice.id(), STAFF_USER, "key-0000000000001301"));
		assertThat(replay.link().id()).isEqualTo(link.id());
		assertThat(replay.url()).isNull();
		InvoiceView other = invoice("500.00");
		assertThatThrownBy(() -> inEthiopia(() -> this.links.create(other.id(), STAFF_USER, "key-0000000000001301")))
			.isInstanceOf(PaymentIdempotencyKeyReusedException.class);

		// A second link for the invoice has its own token; the older one stays active (Q3).
		Link second = create(invoice, "key-0000000000001302");
		assertThat(second.token()).isNotEqualTo(link.token());
		assertThat(inEthiopia(() -> this.links.linksOf(invoice.id()))).extracting(PaymentLinkView::status)
			.containsExactly(PaymentLinkStatus.ACTIVE, PaymentLinkStatus.ACTIVE);
		// A reminder link, for the communications module.
		CreatedPaymentLink reminder = inEthiopia(() -> this.links.createReminderLink(invoice.id()));
		assertThat(reminder.link().origin()).isEqualTo(PaymentLinkOrigin.PAYMENT_REMINDER);
		assertThat(reminder.url()).isNotNull();
		assertThat(reminder.toString()).doesNotContain(reminder.url().toString());
	}

	@Test
	void aLinkHasItsOwnAttemptAndPhoneNumberLimitsAndLeavesAttemptsForThePayer() {
		InvoiceView invoice = invoice("1250.00");
		Link link = create(invoice, "key-0000000000001401");
		String[] phones = { "+251900000411", "+251900000412", "+251900000413" };
		startThroughLink(link, "key-0000000000001410", WALLET, phones[0], false);
		startThroughLink(link, "key-0000000000001411", WALLET, phones[1], true);
		assertThat(invalidThroughLink(link, "key-0000000000001412", WALLET, phones[2]))
			.isEqualTo("phone_number_limit_reached");
		startThroughLink(link, "key-0000000000001413", WALLET, phones[0], true);
		startThroughLink(link, "key-0000000000001414", CARD, null, true);
		startThroughLink(link, "key-0000000000001415", CARD, null, true);

		// attemptsPerPaymentLink (5, illustrative) are used.
		assertThatThrownBy(() -> startThroughLink(link, "key-0000000000001416", CARD, null, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class, conflict -> assertThat(conflict.kind())
				.isEqualTo(PaymentCheckoutConflictException.Kind.ATTEMPTS_EXHAUSTED));
		// A second link shares linkAttemptsPerIntent (6): one more, then none.
		Link second = create(invoice, "key-0000000000001402");
		startThroughLink(second, "key-0000000000001420", CARD, null, true);
		assertThatThrownBy(() -> startThroughLink(second, "key-0000000000001421", CARD, null, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class, conflict -> assertThat(conflict.kind())
				.isEqualTo(PaymentCheckoutConflictException.Kind.ATTEMPTS_EXHAUSTED));
		// The payer still has attempts of the intent's budget (max-attempts-per-intent 10).
		AttemptProgressView payer = inEthiopia(() -> this.checkout.startAttempt(invoice.id(), PAYER,
				"key-0000000000001430", new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, true)));
		assertThat(payer.attempt().channel()).isEqualTo(PaymentAttemptChannel.SIGNED_IN);
	}

	@Test
	void unknownTokensAndBusyClientsAreLimited() {
		for (int i = 0; i < 100; i++) {
			String client = "192.0.2." + i;
			assertThatThrownBy(() -> this.links.resolve(PaymentLinkService.newToken(), client))
				.isInstanceOf(PaymentLinkNotFoundException.class);
		}
		assertThatThrownBy(() -> this.links.resolve(PaymentLinkService.newToken(), "192.0.2.250"))
			.isInstanceOf(PaymentRequestsThrottledException.class);

		CheckoutIntegrationTest.clearRateLimits(this.redis);
		InvoiceView invoice = invoice("1250.00");
		Link link = create(invoice, "key-0000000000001501");
		int perLink = this.properties.links().requestsPerMinutePerLink();
		int perAddress = this.properties.links().requestsPerMinutePerClientIp();
		// Set higher than the per-link limit: many customers share an address behind a carrier's NAT.
		assertThat(perAddress).isGreaterThan(perLink);
		for (int i = 0; i < perLink; i++) {
			this.links.resolve(link.token(), "198.51.100." + i);
		}
		// The link itself, from any address.
		assertThatThrownBy(() -> this.links.resolve(link.token(), "198.51.100.200"))
			.isInstanceOf(PaymentRequestsThrottledException.class);
		CheckoutIntegrationTest.clearRateLimits(this.redis);
		for (int i = 0; i < perAddress; i++) {
			assertThatThrownBy(() -> this.links.resolve(PaymentLinkService.newToken(), CLIENT))
				.isInstanceOf(PaymentLinkNotFoundException.class);
		}
		// One client address, any link.
		assertThatThrownBy(() -> this.links.resolve(link.token(), CLIENT))
			.isInstanceOf(PaymentRequestsThrottledException.class);
	}

	/**
	 * Review of PR #128: while a combined payment holds the invoice, a payment reminder is not sent
	 * and its event is not consumed, so it is resubmitted; once the combined payment has expired
	 * unpaid, the resubmitted event sends the reminder, with its link.
	 */
	@Test
	void aReminderWaitsWhileACombinedPaymentHoldsTheInvoiceAndGoesOutWhenItExpiresUnpaid() {
		InvoiceView invoice = invoice("1250.00");
		InvoiceView other = invoice("300.00");
		PaymentIntentView combined = this.fixtures.intent(invoice.id(), other.id());
		InvoicePaymentReminderDue event = new InvoicePaymentReminderDue(UuidV7.next(), ETHIOPIA, invoice.id(),
				invoice.agreementId(), 1, invoice.dueAt());
		try {
			assertThatThrownBy(() -> inEthiopia(
					() -> this.transactions.executeWithoutResult(status -> this.reminders.handle(event))))
				.isInstanceOf(PaymentReminderNotices.ReminderDeferredException.class);
			assertThat(this.processed.isProcessed(PaymentReminderNotices.CONSUMER, event.eventId())).isFalse();
			assertThat(reminder(event)).isFalse();

			// Only the intent's expiry runs: the invoices' own reminder and due timers are taken away,
			// so no other reminder goes out in this test.
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (:invoices)")
				.param("invoices", List.of(invoice.id(), other.id()))
				.update();
			this.clock.fixAt(combined.expiresAt().plusSeconds(1));
			org.awaitility.Awaitility.await()
				.atMost(PaymentFixtures.TIMEOUT)
				.until(() -> inEthiopia(() -> this.payments.openIntentFor(invoice.id())).isEmpty());
			inEthiopia(() -> this.transactions.executeWithoutResult(status -> this.reminders.handle(event)));

			assertThat(this.processed.isProcessed(PaymentReminderNotices.CONSUMER, event.eventId())).isTrue();
			assertThat(reminder(event)).isTrue();
			assertThat(this.jdbc.sql("SELECT count(*) FROM payment_links WHERE invoice_id = :invoice AND origin = 'PAYMENT_REMINDER'")
				.param("invoice", invoice.id())
				.query(Long.class)
				.single()).isEqualTo(1);
		}
		finally {
			deleteReminder(event);
		}
	}

	private boolean reminder(InvoicePaymentReminderDue event) {
		return inEthiopia(() -> this.notifications.find(event.eventId(), PaymentReminderNotices.TYPE,
				Recipient.customer(PAYER)))
			.isPresent();
	}

	/** The reminder's notification, once its deliveries are final. */
	private void deleteReminder(InvoicePaymentReminderDue event) {
		String ofEvent = "SELECT id FROM notifications WHERE notification_type = :type AND source_event_id = :event";
		org.awaitility.Awaitility.await()
			.atMost(PaymentFixtures.TIMEOUT)
			.until(() -> this.jdbc.sql("SELECT count(*) FROM notification_deliveries WHERE notification_id IN ("
					+ ofEvent + ") AND status IN ('PENDING', 'RETRYING')")
				.param("type", PaymentReminderNotices.TYPE)
				.param("event", event.eventId())
				.query(Long.class)
				.single() == 0);
		this.jdbc.sql("DELETE FROM notification_deliveries WHERE notification_id IN (" + ofEvent + ")")
			.param("type", PaymentReminderNotices.TYPE)
			.param("event", event.eventId())
			.update();
		this.jdbc.sql("DELETE FROM notifications WHERE notification_type = :type AND source_event_id = :event")
			.param("type", PaymentReminderNotices.TYPE)
			.param("event", event.eventId())
			.update();
	}

	private String invalidThroughLink(Link link, String key, String method, @Nullable String phone) {
		try {
			startThroughLink(link, key, method, phone, true);
		}
		catch (PaymentInvalidInputException invalid) {
			return invalid.error().code();
		}
		throw new AssertionError("Expected 422");
	}

	private AttemptProgressView startThroughLink(Link link, String key, String method, @Nullable String phone,
			boolean acknowledged) {
		return inLink(link, access -> this.links.startAttempt(access, key,
				new PaymentAttemptRequest(method, Money.of("1250.00", "ETB"), phone, acknowledged)));
	}

	private AttemptProgressView startSignedIn(InvoiceView invoice, String key, String method, String amount) {
		return inEthiopia(() -> this.checkout.startAttempt(invoice.id(), PAYER, key,
				new PaymentAttemptRequest(method, Money.of(amount, "ETB"), null, false)));
	}

	/** Resolves the link's token, as a request would, and acts in the link's market. */
	private <T> T inLink(Link link, Function<PaymentLinkAccess, T> operation) {
		PaymentLinkAccess access = this.links.resolve(link.token(), CLIENT);
		return MarketScope.call(access.marketId(), () -> operation.apply(access));
	}

	private Link create(InvoiceView invoice, String key) {
		CreatedPaymentLink created = inEthiopia(() -> this.links.create(invoice.id(), STAFF_USER, key));
		String url = String.valueOf(created.url());
		assertThat(url).startsWith("https://www.example.test/pay/");
		return new Link(created.link().id(), url.substring(url.lastIndexOf('/') + 1));
	}

	private InvoiceView invoice(String amount) {
		return this.fixtures.issuedInvoice(order(), amount);
	}

	private AgreementView order() {
		if (this.order == null) {
			this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 6, 14), PAYER);
		}
		return this.order;
	}

	private static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** A created link: its ID and its token, which only the test (the URL's receiver) holds. */
	record Link(UUID id, String token) {

		@Override
		public String toString() {
			return "Link[" + this.id + "]";
		}

	}

}
