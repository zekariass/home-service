package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.money.Money;

/**
 * Test data for the payment tests: issued invoices, intents and attempts in the seeded Ethiopia
 * market through the published APIs, webhooks posted to the real endpoint, waiting until the
 * asynchronous steps (inbox, verify and allocation listeners) are done, and the clean-up.
 * <p>
 * <b>Every amount here is illustrative</b> (Design §5.2). Invoices, status history, ledger entries
 * and payment allocations cannot be deleted; tests use fresh records and compare relative to them.
 */
final class PaymentFixtures {

	static final String MARKET = "ET";

	/** An illustrative method the test configuration routes to the fake gateway. */
	static final String WALLET = "fake-wallet";

	static final String CARD = "fake-card";

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	private final InvoiceService invoices;

	private final PaymentService payments;

	private final FakePaymentGateway fake;

	private final JdbcClient jdbc;

	private final int port;

	private final List<UUID> intentIds = new ArrayList<>();

	private final List<UUID> invoiceIds = new ArrayList<>();

	PaymentFixtures(InvoiceService invoices, PaymentService payments, FakePaymentGateway fake, JdbcClient jdbc,
			int port) {
		this.invoices = invoices;
		this.payments = payments;
		this.fake = fake;
		this.jdbc = jdbc;
		this.port = port;
	}

	/** An issued additional invoice of {@code amount} ETB on the agreement. */
	InvoiceView issuedInvoice(AgreementView agreement, String amount) {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(agreement.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of(amount, "ETB"))), STAFF, "test"));
		InvoiceView issued = inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "test"));
		this.invoiceIds.add(issued.id());
		return issued;
	}

	PaymentIntentView intent(UUID... invoiceIds) {
		PaymentIntentView intent = inEthiopia(() -> this.payments.createIntent(List.of(invoiceIds), STAFF, "test"));
		this.intentIds.add(intent.id());
		return intent;
	}

	PaymentAttemptView start(UUID intentId, String method, String idempotencyKey) {
		return inEthiopia(() -> this.payments.startAttempt(intentId, method, idempotencyKey, STAFF, "test"));
	}

	PaymentIntentView intentNow(UUID intentId) {
		return inEthiopia(() -> this.payments.get(intentId));
	}

	PaymentAttemptView attemptNow(UUID attemptId) {
		return inEthiopia(() -> this.payments.getAttempt(attemptId));
	}

	InvoiceView invoiceNow(UUID invoiceId) {
		return inEthiopia(() -> this.invoices.get(invoiceId));
	}

	/** Posts a fake-gateway webhook about the attempt, signed now, and returns the HTTP status. */
	int postWebhook(String eventId, String type, UUID attemptId, Instant signedAt) {
		FakePaymentGateway.SignedWebhook webhook = this.fake.webhook(MARKET,
				this.fake.webhookBody(eventId, type, attemptId), signedAt);
		return post("/api/v1/payments/webhooks/fake/" + MARKET, webhook.headers(), webhook.body());
	}

	/** Posts a raw request to a webhook path and returns the HTTP status. */
	int post(String path, Map<String, String> headers, String body) {
		return RestClient.create("http://localhost:" + this.port)
			.post()
			.uri(path)
			.contentType(MediaType.APPLICATION_JSON)
			.headers(httpHeaders -> headers.forEach(httpHeaders::set))
			.body(body.getBytes(StandardCharsets.UTF_8))
			.exchange((request, response) -> response.getStatusCode().value());
	}

	/** How many webhooks of the fake gateway the inbox stored with this event ID (0 or 1). */
	long storedWebhooks(String eventId) {
		return this.jdbc.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = 'fake' AND external_event_id = :id")
			.param("id", eventId)
			.query(Long.class)
			.single();
	}

	/** The stored (redacted) payload of a fake-gateway webhook. */
	String storedPayload(String eventId) {
		return this.jdbc.sql("SELECT payload FROM shared_webhook_inbox WHERE source = 'fake' AND external_event_id = :id")
			.param("id", eventId)
			.query(String.class)
			.single();
	}

	/** The ledger transactions posted for a payment (the successful attempt). */
	List<String> ledgerPostings(UUID paymentId) {
		return this.jdbc
			.sql("SELECT posting_rule FROM ledger_transactions WHERE market_id = :market AND reference_id = :id "
					+ "ORDER BY posted_at")
			.param("market", ETHIOPIA)
			.param("id", paymentId)
			.query(String.class)
			.list();
	}

	/**
	 * Waits until the fake gateway's webhooks are all processed and no event publication about the
	 * test's intents or their attempts is still incomplete: the asynchronous steps are done
	 * ({@link ListenerCompletion}). Fails at once when one of their listeners failed.
	 */
	void awaitQuiet() {
		ListenerCompletion.awaitFinished(this.jdbc, TIMEOUT, this::intentsAndAttempts, () -> this.jdbc
			.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = 'fake' AND status = 'RECEIVED'")
			.query(Long.class)
			.single() == 0);
	}

	/** The test's intents and their attempts, which the events of their listeners name. */
	private List<UUID> intentsAndAttempts() {
		trackIntentsOfInvoices();
		List<UUID> ids = new ArrayList<>(this.intentIds);
		for (UUID intentId : this.intentIds) {
			ids.addAll(this.jdbc.sql("SELECT id FROM payment_attempts WHERE intent_id = :intent")
				.param("intent", intentId)
				.query(UUID.class)
				.list());
		}
		return ids;
	}

	/**
	 * Waits for the asynchronous steps, then deletes the intents the test made with their attempts,
	 * invoice shares and timers. Status history, ledger entries and allocations stay. If a listener
	 * failed or the wait timed out, it still deletes, and then rethrows.
	 */
	void deleteCreated() {
		ListenerCompletion.thenCleanUp(this::awaitQuiet, this::deleteRows);
	}

	private void deleteRows() {
		trackIntentsOfInvoices();
		for (UUID intentId : this.intentIds) {
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id = :intent").param("intent", intentId).update();
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (SELECT id FROM payment_attempts WHERE intent_id = :intent)")
				.param("intent", intentId)
				.update();
			this.jdbc.sql("""
					DELETE FROM payment_idempotency_keys
					WHERE attempt_id IN (SELECT id FROM payment_attempts WHERE intent_id = :intent)
					""").param("intent", intentId).update();
			// One statement: the intent and its attempts reference each other.
			this.jdbc.sql("""
					WITH attempts AS (DELETE FROM payment_attempts WHERE intent_id = :intent),
					     shares AS (DELETE FROM payment_intent_invoices WHERE intent_id = :intent)
					DELETE FROM payment_intents WHERE id = :intent
					""").param("intent", intentId).update();
		}
		this.intentIds.clear();
		for (UUID invoiceId : this.invoiceIds) {
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (SELECT id FROM payment_links WHERE invoice_id = :invoice)")
				.param("invoice", invoiceId)
				.update();
			this.jdbc.sql("""
					DELETE FROM payment_idempotency_keys
					WHERE payment_link_id IN (SELECT id FROM payment_links WHERE invoice_id = :invoice)
					""").param("invoice", invoiceId).update();
			this.jdbc.sql("DELETE FROM payment_links WHERE invoice_id = :invoice").param("invoice", invoiceId).update();
		}
		this.invoiceIds.clear();
	}

	/** The intents a checkout raised for the test's invoices, so they are waited for and deleted too. */
	private void trackIntentsOfInvoices() {
		for (UUID invoiceId : this.invoiceIds) {
			for (UUID intentId : this.jdbc.sql("SELECT intent_id FROM payment_intent_invoices WHERE invoice_id = :invoice")
				.param("invoice", invoiceId)
				.query(UUID.class)
				.list()) {
				if (!this.intentIds.contains(intentId)) {
					this.intentIds.add(intentId);
				}
			}
		}
	}

	/** Tracks an intent made another way (for example in a lifecycle test), for the clean-up. */
	void track(UUID intentId) {
		this.intentIds.add(intentId);
	}

}
