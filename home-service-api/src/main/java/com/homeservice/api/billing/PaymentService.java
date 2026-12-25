package com.homeservice.api.billing;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.payment.PaymentGatewayRouter;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.PaymentVerificationRequested;
import com.homeservice.api.billing.payment.gateway.GatewayCheckout;
import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentLookup;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentRequest;
import com.homeservice.api.billing.payment.gateway.GatewayVerification;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptEntity;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIntentInvoiceEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIntentInvoiceRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentRepository;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.LedgerService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The payment core's published API (Design §10.1, §10.2, §10.5): payment intents against invoices,
 * payment attempts through a gateway, and their server-side confirmation.
 * <p>
 * <b>Intents.</b> {@link #createIntent} raises an intent against one or more issued invoices of one
 * payer (never directly against an order, Design §10.11), for what they still owe. Its amount and
 * currency are fixed, and it expires after {@code home-service.payments.intent-lifetime} (a durable
 * timer) unless it is paid.
 * <p>
 * <b>Attempts.</b> {@link #startAttempt} starts one try at paying an intent with a payment method;
 * the routing selects the gateway. The attempt is committed first (the dispatch record), then the
 * gateway is called outside any transaction with the attempt's ID as its idempotency key, then its
 * answer is stored. The same client idempotency key on the same intent is the same attempt: a retry
 * (after a timeout, a 409 or a 503) asks the gateway again with the same gateway idempotency key and
 * never starts a second charge.
 * <p>
 * <b>Confirmation.</b> Nothing a client sends marks a payment successful. A signature-checked
 * webhook (stored in the webhook inbox) or the customer's return from the checkout only asks for a
 * server-side verify call ({@link PaymentVerificationRequested}); the verify answer is what moves an
 * attempt to succeeded or failed (Design §10.1 step 5). Out-of-order, late and duplicate webhooks
 * therefore all end in the gateway's actual state.
 * <p>
 * <b>One success per intent, one open intent per invoice.</b> A confirmation locks the intent, then
 * the attempt. The first confirmed success pays the intent; a later one, or one for invoices that
 * were paid another way meanwhile, becomes {@link PaymentAttemptStatus#DUPLICATE}
 * ({@link DuplicatePaymentCaptured}, for a refund). The database's partial unique index refuses a
 * second succeeded attempt even if that locking were bypassed, and its unique open invoice lets an
 * invoice have only one open intent, so two checkouts for one invoice cannot both be started.
 * <p>
 * <b>On success</b>, in the confirming transaction: the intent is paid, its expiry timer cancelled,
 * and {@code payment-received} posted to the ledger. After commit, a listener allocates the payment
 * to the intent's invoices through {@link InvoiceService#allocatePayment} (idempotent per payment),
 * which settles them and lets billing confirm the agreement's first payment.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's {@link MarketScope} and never enters one.
 * {@link #startAttempt} and the verify and allocation steps call outside systems, so they must be
 * called outside a transaction: they run their own short ones.
 */
@Service
public class PaymentService {

	/** Timer action: an intent's expiry. */
	static final String EXPIRE_ACTION = "billing.payment-intent.expire";

	/**
	 * Timer action: an attempt's last verify call, after its countdown and the grace period, which
	 * ends an attempt the gateway still has no record of ({@code confirm-not-found}).
	 */
	static final String FINAL_VERIFY_ACTION = "billing.payment-attempt.final-verify";

	/** The cause of the verify call that {@link #FINAL_VERIFY_ACTION} asks for. */
	static final String FINAL_VERIFY_CAUSE = "final-verify";

	/** The source recorded for the payment core's own changes. */
	static final String SOURCE = "payments";

	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	private static final Pattern METHOD = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 100;

	private static final Actor PAYMENTS = Actor.system("billing-payments");

	private final PaymentIntentRepository intents;

	private final PaymentIntentInvoiceRepository intentInvoices;

	private final PaymentAttemptRepository attempts;

	private final InvoiceService invoices;

	private final PaymentGatewayRouter router;

	private final CurrencyDefinitions currencies;

	private final StatusHistory history;

	private final LedgerService ledger;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final PaymentProperties properties;

	private final TransactionTemplate transactions;

	private final TransactionTemplate readOnly;

	private final Clock clock;

	PaymentService(PaymentIntentRepository intents, PaymentIntentInvoiceRepository intentInvoices,
			PaymentAttemptRepository attempts, InvoiceService invoices, PaymentGatewayRouter router,
			CurrencyDefinitions currencies, StatusHistory history, LedgerService ledger, Timers timers,
			ApplicationEventPublisher events, PaymentProperties properties, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.intents = intents;
		this.intentInvoices = intentInvoices;
		this.attempts = attempts;
		this.invoices = invoices;
		this.router = router;
		this.currencies = currencies;
		this.history = history;
		this.ledger = ledger;
		this.timers = timers;
		this.events = events;
		this.properties = properties;
		this.transactions = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
		this.clock = clock;
	}

	// --- Intents ---

	/**
	 * Raises a payment intent for what the invoices still owe (Design §10.1 step 2, §10.11): one
	 * payer's issued invoices in one currency, each paid in full. It is open until it is paid or
	 * expires.
	 * <p>
	 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 5): whether a customer may pay part of an
	 * invoice (billing accepts part payments) is not decided; built: each invoice's whole balance.
	 * <p>
	 * An invoice has at most one open intent (the database enforces it). An open intent past its
	 * expiry is expired here, so a new one can be raised at once; an open intent that is still valid
	 * is kept and the request refused: pay that one ({@link #openIntentFor}). An intent frees its
	 * invoices' slot when it leaves OPEN, also when it is paid, but the invoice shows the payment only
	 * once its allocation commits, after that: until then (an intent for the invoice is {@code PAID})
	 * no intent is raised and no attempt started for the invoice ({@code PAYMENT_BEING_ALLOCATED}).
	 * Checked after the older intents' locks, so a payment that committed while this request waited
	 * is seen.
	 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 9): whether a new checkout should instead
	 * replace the open intent (and what then happens to its pending attempts) is not decided.
	 * @param actor the payer, staff or the system
	 * @throws InvoiceNotFoundException if the market has no such invoice
	 * @throws PaymentRefusedException without invoices, for an invoice that takes no payment or owes
	 * nothing, for invoices of different payers or currencies, for another customer, for an
	 * invoice that already has an open intent, or for one whose captured payment is not allocated yet
	 */
	@Transactional
	public PaymentIntentView createIntent(List<UUID> invoiceIds, Actor actor, String source) {
		UUID marketId = MarketScope.require();
		if (invoiceIds.isEmpty() || new HashSet<>(invoiceIds).size() != invoiceIds.size()) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.NO_INVOICES,
					"A payment intent pays at least one invoice, each once");
		}
		List<InvoiceView> payable = new ArrayList<>();
		for (UUID invoiceId : invoiceIds) {
			InvoiceView invoice = this.invoices.get(invoiceId);
			if (!invoice.status().acceptsPayment() || !invoice.balance().isPositive()) {
				throw new PaymentRefusedException(PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE,
						"Invoice " + invoice.id() + " (" + invoice.status() + ") has nothing to pay");
			}
			InvoiceView first = payable.isEmpty() ? invoice : payable.getFirst();
			if (!invoice.payerCustomerId().equals(first.payerCustomerId())
					|| !invoice.currency().equals(first.currency())) {
				throw new PaymentRefusedException(PaymentRefusedException.Reason.INVOICES_DIFFER,
						"One payment intent pays invoices of one payer in one currency");
			}
			payable.add(invoice);
		}
		UUID payer = payable.getFirst().payerCustomerId();
		requireMayPay(actor, payer);
		// In ID order, so two requests for overlapping invoices lock the older intents in one order.
		invoiceIds.stream().sorted().forEach(this::releaseExpiredOpenIntent);
		this.intentInvoices.flush();
		// After those locks: an intent that was being paid meanwhile is seen PAID here.
		invoiceIds.forEach(this::requireNoPaymentBeingAllocated);
		CurrencyDefinition currency = this.currencies.require(payable.getFirst().currency());
		Money amount = payable.stream().map(InvoiceView::balance).reduce(Money::plus).orElseThrow();
		Instant now = now();
		PaymentIntentEntity intent = this.intents
			.save(new PaymentIntentEntity(payer, amount, currency, now.plus(this.properties.intentLifetime())));
		for (InvoiceView invoice : payable) {
			this.intentInvoices
				.save(new PaymentIntentInvoiceEntity(intent.id(), invoice.id(), invoice.balance(), currency));
		}
		try {
			this.intentInvoices.flush();
		}
		catch (DataIntegrityViolationException concurrent) {
			// A concurrent request raised an open intent for one of the invoices first.
			throw new PaymentRefusedException(PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT,
					"An invoice of the request got an open payment intent meanwhile");
		}
		this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_INTENT, intent.id(), marketId,
				intent.getStatus(), "CREATE", actor, source, null, now));
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(PaymentRecords.PAYMENT_INTENT, intent.id()), EXPIRE_ACTION, intent.getExpiresAt())
			.withIdempotencyKey(EXPIRE_ACTION + ":" + intent.id()));
		return intentView(intent);
	}

	/**
	 * The open payment intent of an invoice, if it has one (at most one).
	 */
	@Transactional(readOnly = true)
	public Optional<PaymentIntentView> openIntentFor(UUID invoiceId) {
		MarketScope.require();
		return this.intentInvoices.findByOpenInvoiceId(invoiceId)
			.flatMap(share -> this.intents.findById(share.getIntentId()))
			.filter(intent -> intent.getStatus() == PaymentIntentStatus.OPEN)
			.map(this::intentView);
	}

	/**
	 * Expires the invoice's open intent if it is past its expiry; refuses if it is still valid. Only
	 * the holder's ID is read before its lock, and its shares after it, so a request that waited for
	 * a concurrent replacement or payment sees their result, not a stale copy.
	 */
	private void releaseExpiredOpenIntent(UUID invoiceId) {
		Optional<UUID> holder = this.intentInvoices.findOpenIntentIdByInvoiceId(invoiceId);
		if (holder.isEmpty()) {
			return;
		}
		PaymentIntentEntity other = lockedIntent(holder.get());
		if (other.getStatus() != PaymentIntentStatus.OPEN) {
			// It left OPEN while this request waited for its lock (and so released the slot). A
			// concurrent request may have raised a new intent for the invoice since: look again.
			closeShares(other.id());
			releaseExpiredOpenIntent(invoiceId);
		}
		else if (now().isBefore(other.getExpiresAt())) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT,
					"Invoice " + invoiceId + " has an open payment intent, " + other.id());
		}
		else {
			applyIntent(other, PaymentIntentEvent.EXPIRE, PAYMENTS, "expired when a new intent was raised");
		}
	}

	/**
	 * No payment for the invoice is captured and waiting for its allocation: its intent left OPEN (and
	 * freed the invoice's slot) when it was paid, but the invoice shows the payment only once the
	 * allocation commits, after it.
	 */
	private void requireNoPaymentBeingAllocated(UUID invoiceId) {
		if (this.intentInvoices.countIntentsIn(invoiceId, List.of(PaymentIntentStatus.PAID)) > 0) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.PAYMENT_BEING_ALLOCATED,
					"A payment for invoice " + invoiceId + " is captured and not allocated yet");
		}
	}

	// --- Attempts ---

	/**
	 * Starts an attempt to pay an intent with a payment method (Design §10.1 step 3), or returns the
	 * attempt already started with this idempotency key. The gateway is asked only after the attempt
	 * is committed, outside any transaction. The returned attempt is {@code PENDING} with the
	 * gateway's checkout URL (or none, for a prompt on the customer's phone), or {@code FAILED} if the
	 * gateway refused.
	 * <p>
	 * Package-private since P1.D1: customers and payment links start attempts through
	 * {@link CheckoutService} and {@link PaymentLinkService}, which serialise the starts of an invoice,
	 * warn about an earlier attempt still awaiting the customer, and keep the link budgets. This
	 * lower-level start does none of that, so no other module may call it.
	 * <p>
	 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 3): how many attempts an intent may have, and
	 * whether a new one may start while another is still pending (the customer could then pay
	 * twice; the second success becomes a duplicate), are not decided. Built: up to
	 * {@code home-service.payments.max-attempts-per-intent} (illustrative), pending or not.
	 * @param method a payment method code the market offers
	 * @param idempotencyKey the client's key for this request, 1 to 100 characters
	 * @param actor the payer, staff or the system
	 * @throws PaymentIntentNotFoundException if the market has no such intent
	 * @throws PaymentRefusedException if the intent is not open, the market does not offer the method,
	 * the key was used for another method, the attempts are used up, or the actor may not pay it
	 * @throws PaymentGatewayUnavailableException if the gateway's answer is unknown; retry with the
	 * same idempotency key
	 * @throws IllegalTransactionStateException if called inside a transaction
	 */
	PaymentAttemptView startAttempt(UUID intentId, String method, String idempotencyKey, Actor actor,
			String source) {
		requireNoTransaction();
		MarketScope.require();
		if (!METHOD.matcher(method).matches()) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE,
					"Not a payment method code");
		}
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
			throw new IllegalArgumentException("An idempotency key has 1 to 100 characters");
		}
		Dispatch dispatch = inTransaction(() -> recordAttempt(intentId, method, idempotencyKey, actor, source));
		if (dispatch.status() != PaymentAttemptStatus.CREATED) {
			return inReadOnlyTransaction(() -> attemptView(attempt(dispatch.attemptId())));
		}
		callGateway(dispatch, null, () -> {
		});
		return inReadOnlyTransaction(() -> attemptView(attempt(dispatch.attemptId())));
	}

	/**
	 * Asks the attempt's gateway to start the committed attempt, outside any transaction, and records
	 * its answer: the attempt becomes {@code PENDING}, or {@code FAILED} if the gateway refused.
	 * {@code afterAnswer} runs in the transaction that records the answer.
	 * @param phoneNumber the number the gateway prompts, passed on and never stored or logged
	 * @throws PaymentGatewayUnavailableException if the gateway's answer is unknown; the attempt stays
	 * {@code CREATED}, and asking again uses the same gateway idempotency key
	 */
	void callGateway(Dispatch dispatch, @Nullable String phoneNumber, Runnable afterAnswer) {
		requireNoTransaction();
		PaymentGateway gateway = this.router.gateway(dispatch.gateway())
			.orElseThrow(() -> new IllegalStateException("No adapter for gateway " + dispatch.gateway()));
		GatewayCheckout checkout;
		try {
			checkout = gateway.createPayment(new GatewayPaymentRequest(dispatch.marketCode(), dispatch.attemptId(),
					dispatch.attemptId().toString(), dispatch.method(), dispatch.amount(), phoneNumber));
		}
		catch (GatewayException failed) {
			if (!failed.definitive()) {
				throw new PaymentGatewayUnavailableException(
						"Gateway " + gateway.id() + " did not start attempt " + dispatch.attemptId(), failed);
			}
			transactionally(() -> {
				refuseDispatch(dispatch.attemptId(), failed.code());
				afterAnswer.run();
			});
			return;
		}
		catch (RuntimeException unknown) {
			throw new PaymentGatewayUnavailableException(
					"Gateway " + gateway.id() + " did not start attempt " + dispatch.attemptId(), unknown);
		}
		transactionally(() -> {
			recordDispatch(dispatch.attemptId(), checkout);
			afterAnswer.run();
		});
	}

	private Dispatch recordAttempt(UUID intentId, String method, String idempotencyKey, Actor actor, String source) {
		PaymentIntentEntity intent = lockedIntent(intentId);
		requireMayPay(actor, intent.getPayerCustomerId());
		Optional<PaymentAttemptEntity> existing = this.attempts.findByIntentIdAndIdempotencyKey(intentId,
				idempotencyKey);
		if (existing.isPresent()) {
			if (!existing.get().getMethod().equals(method)) {
				throw new PaymentRefusedException(PaymentRefusedException.Reason.IDEMPOTENCY_KEY_REUSED,
						"This idempotency key started an attempt with another method");
			}
			if (existing.get().getStatus() == PaymentAttemptStatus.CREATED) {
				// The gateway never acknowledged it: asking again opens a checkout, so only while the
				// intent can still be paid.
				requireOpen(intent);
				requireStillOwed(intent);
			}
			return dispatch(existing.get(), intent);
		}
		requireOpen(intent);
		if (this.attempts.countByIntentId(intentId) >= this.properties.maxAttemptsPerIntent()) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.TOO_MANY_ATTEMPTS,
					"Payment intent " + intentId + " has had all its attempts");
		}
		requireStillOwed(intent);
		String marketCode = marketCode();
		PaymentGateway gateway = this.router.route(marketCode, method)
			.orElseThrow(() -> new PaymentRefusedException(PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE,
					"Market " + marketCode + " offers no payment method " + method));
		PaymentProperties.Method settings = this.properties.method(marketCode, method).orElseThrow();
		PaymentAttemptEntity attempt = recordNewAttempt(intent, method, gateway, settings, idempotencyKey, null, null,
				null, actor, source);
		return dispatch(attempt, intent);
	}

	/**
	 * Records a new attempt of an open intent (the dispatch record), with its history and its final
	 * verify timer, in the caller's transaction. The caller has locked the intent and checked that it
	 * may have another attempt.
	 * @param paymentLinkId the payment link it is started through, if any
	 * @param phoneNumberMasked the prompted number, all but the last two digits masked, if any
	 * @param phoneNumberPseudonym that number's keyed HMAC, with the masked number
	 */
	PaymentAttemptEntity recordNewAttempt(PaymentIntentEntity intent, String method, PaymentGateway gateway,
			PaymentProperties.Method settings, String idempotencyKey, @Nullable UUID paymentLinkId,
			@Nullable String phoneNumberMasked, byte @Nullable [] phoneNumberPseudonym, Actor actor, String source) {
		Instant now = now();
		Instant customerActionExpiresAt = (settings.customerActionTimeout() != null)
				? now.plus(settings.customerActionTimeout()) : null;
		PaymentAttemptEntity attempt = this.attempts.save(new PaymentAttemptEntity(intent.id(), method, gateway.id(),
				idempotencyKey, settings.customerAction(), paymentLinkId, customerActionExpiresAt, phoneNumberMasked,
				phoneNumberPseudonym));
		this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_ATTEMPT, attempt.id(),
				MarketScope.require(), attempt.getStatus(), "START", actor, source, null, now));
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(PaymentRecords.PAYMENT_ATTEMPT, attempt.id()), FINAL_VERIFY_ACTION,
					finalVerifyDue(customerActionExpiresAt, now))
			.withIdempotencyKey(FINAL_VERIFY_ACTION + ":" + attempt.id()));
		return attempt;
	}

	/**
	 * When an attempt's last verify call runs: the end of the customer's countdown, or its start
	 * without one, plus the grace period.
	 */
	private Instant finalVerifyDue(@Nullable Instant customerActionExpiresAt, Instant createdAt) {
		return Objects.requireNonNullElse(customerActionExpiresAt, createdAt)
			.plus(this.properties.checkout().attemptNotFoundGrace());
	}

	/** The intent can still be paid: open, and not past its expiry. */
	void requireOpen(PaymentIntentEntity intent) {
		if (intent.getStatus() != PaymentIntentStatus.OPEN || !now().isBefore(intent.getExpiresAt())) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.INTENT_NOT_OPEN,
					"Payment intent " + intent.id() + " is " + intent.getStatus());
		}
	}

	/**
	 * Each invoice of the intent still owes exactly what the intent pays for it: it was not paid,
	 * voided or credited since the intent was raised.
	 */
	void requireStillOwed(PaymentIntentEntity intent) {
		for (PaymentIntentInvoiceEntity share : this.intentInvoices.findByIntentIdOrderByInvoiceId(intent.id())) {
			requireNoPaymentBeingAllocated(share.getInvoiceId());
			InvoiceView invoice = this.invoices.get(share.getInvoiceId());
			if (!invoice.status().acceptsPayment() || !invoice.balance().equals(share.getAmount())) {
				throw new PaymentRefusedException(PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE,
						"Invoice " + invoice.id() + " (" + invoice.status() + ") no longer owes what intent "
								+ intent.id() + " pays");
			}
		}
	}

	/** The attempt as committed, with the amount at exactly its currency's decimals for the gateway. */
	Dispatch dispatch(PaymentAttemptEntity attempt, PaymentIntentEntity intent) {
		Money amount = intent.getAmount().toCurrencyPrecision(this.currencies.require(intent.getAmount().currency()));
		return new Dispatch(attempt.id(), attempt.getStatus(), attempt.getGateway(), attempt.getMethod(), marketCode(),
				amount);
	}

	private PaymentAttemptView recordDispatch(UUID attemptId, GatewayCheckout checkout) {
		PaymentAttemptEntity attempt = lockedAttempt(attemptId);
		attempt.recordCheckout(checkout.gatewayTransactionId(),
				(checkout.checkoutUrl() != null) ? checkout.checkoutUrl().toString() : null);
		// A confirmation may have got here first: then the attempt has moved on already.
		if (attempt.getStatus() == PaymentAttemptStatus.CREATED) {
			applyAttempt(attempt, PaymentAttemptEvent.DISPATCH, PAYMENTS, PaymentAttemptLifecycle.Context.NONE,
					null);
		}
		return attemptView(attempt);
	}

	private PaymentAttemptView refuseDispatch(UUID attemptId, String failureCode) {
		PaymentAttemptEntity attempt = lockedAttempt(attemptId);
		if (attempt.getStatus() == PaymentAttemptStatus.CREATED) {
			attempt.recordFailure(failureCode);
			applyAttempt(attempt, PaymentAttemptEvent.REFUSE_DISPATCH, PAYMENTS, PaymentAttemptLifecycle.Context.NONE,
					"gateway refused: " + failureCode);
		}
		return attemptView(attempt);
	}

	/**
	 * The customer came back from the checkout (a return URL or the app's success screen). That is
	 * no proof of payment (Design §10.1 step 5): it only asks for a server-side verify call, which
	 * runs after commit. Whatever the client claims is not an argument here.
	 * @throws PaymentAttemptNotFoundException if the market has no such attempt
	 */
	@Transactional
	public void customerReturned(UUID attemptId) {
		requestVerification(attempt(attemptId), "customer-return");
	}

	/**
	 * A signature-checked webhook about an attempt was processed (from the webhook inbox): asks for
	 * a server-side verify call. An event about an attempt this market does not know, or that another
	 * gateway handles, is ignored.
	 * @return whether verification was requested
	 */
	@Transactional
	boolean webhookReceived(UUID attemptId, String gateway) {
		MarketScope.require();
		Optional<PaymentAttemptEntity> attempt = this.attempts.findById(attemptId);
		if (attempt.isEmpty() || !attempt.get().getGateway().equals(gateway)) {
			log.info("Ignored a {} webhook about payment attempt {}, which this market does not have", gateway,
					attemptId);
			return false;
		}
		requestVerification(attempt.get(), "webhook");
		return true;
	}

	/**
	 * The attempt's final verify timer fired: asks for its last verify call, unless it is final
	 * already (a confirmed success, a failure, a duplicate or an expiry).
	 */
	@Transactional
	void finalVerificationDue(UUID attemptId) {
		MarketScope.require();
		this.attempts.findById(attemptId)
			.filter(attempt -> !attempt.getStatus().isFinal())
			.ifPresent(attempt -> requestVerification(attempt, FINAL_VERIFY_CAUSE));
	}

	void requestVerification(PaymentAttemptEntity attempt, String cause) {
		this.events.publishEvent(
				new PaymentVerificationRequested(UuidV7.next(), MarketScope.require(), attempt.id(), cause));
	}

	// --- Server-side verification ---

	/**
	 * Asks the attempt's gateway for the payment's state, server-side and outside any transaction,
	 * and applies the answer: a success (of the intent's exact amount) pays the intent, or becomes a
	 * duplicate if another attempt already paid it; a failure fails the attempt; anything else
	 * changes nothing. Repeating it is harmless. Runs from {@link PaymentListeners}.
	 * @throws GatewayException if the gateway does not answer (the listener is retried)
	 */
	void verify(UUID attemptId) {
		verify(attemptId, false);
	}

	/**
	 * As {@link #verify(UUID)}; on the attempt's last try ({@link #FINAL_VERIFY_ACTION}), an attempt
	 * the gateway still has no record of, after the grace period, is ended ({@code CONFIRM_NOT_FOUND}),
	 * and one that is still not final otherwise is logged for the operations queue (follow-up).
	 */
	void verify(UUID attemptId, boolean finalTry) {
		requireNoTransaction();
		Optional<Verifiable> verifiable = inReadOnlyTransaction(() -> this.attempts.findById(attemptId)
			.filter(attempt -> attempt.getStatus() != PaymentAttemptStatus.SUCCEEDED
					&& attempt.getStatus() != PaymentAttemptStatus.DUPLICATE)
			.map(attempt -> new Verifiable(attempt.getGateway(), attempt.getGatewayTransactionId(), marketCode())));
		if (verifiable.isEmpty()) {
			return;
		}
		PaymentGateway gateway = this.router.gateway(verifiable.get().gateway())
			.orElseThrow(() -> new IllegalStateException("No adapter for gateway " + verifiable.get().gateway()));
		GatewayVerification answer = gateway.verify(new GatewayPaymentLookup(verifiable.get().marketCode(), attemptId,
				verifiable.get().gatewayTransactionId()));
		transactionally(() -> applyVerification(attemptId, gateway.id(), answer, finalTry));
	}

	/**
	 * Applies a verify answer, with the intent and then the attempt locked. Only the intent's ID is
	 * read before the locks, so no stale copy of the attempt is held while waiting for them.
	 */
	void applyVerification(UUID attemptId, String gatewayId, GatewayVerification answer) {
		applyVerification(attemptId, gatewayId, answer, false);
	}

	private void applyVerification(UUID attemptId, String gatewayId, GatewayVerification answer, boolean finalTry) {
		MarketScope.require();
		UUID intentId = this.attempts.findIntentIdById(attemptId)
			.orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
		PaymentIntentEntity intent = lockedIntent(intentId);
		PaymentAttemptEntity attempt = lockedAttempt(attemptId);
		if (answer.merchantReference() != null && !answer.merchantReference().equals(attemptId)) {
			log.warn("Gateway {} answered a verify of payment attempt {} about another payment; ignored", gatewayId,
					attemptId);
			return;
		}
		Actor gateway = Actor.gateway(gatewayId);
		if (!attempt.recordGatewayTransaction(answer.gatewayTransactionId())) {
			log.warn("Gateway {} reports another transaction ID for payment attempt {} than it gave before; "
					+ "the first is kept", gatewayId, attemptId);
		}
		PaymentAttemptStatus status = attempt.getStatus();
		switch (answer.status()) {
			case SUCCEEDED -> {
				if (status == PaymentAttemptStatus.SUCCEEDED || status == PaymentAttemptStatus.DUPLICATE) {
					return;
				}
				Money reported = answer.amount();
				if (reported == null || !reported.equals(intent.getAmount())) {
					// Never accept a success for another amount: record the report for reconciliation
					// (Design §10.10, P1.D4) and leave the attempt unconfirmed.
					log.warn("Gateway {} reports payment attempt {} succeeded for another amount than its intent; "
							+ "left unconfirmed for reconciliation", gatewayId, attemptId);
					if (attempt.recordAmountMismatch((reported != null) ? reported.amount() : null,
							(reported != null) ? reported.currency() : null, now())) {
						this.events.publishEvent(new PaymentAmountMismatch(UuidV7.next(), MarketScope.require(),
								intentId, attemptId, attempt.getGateway()));
					}
					return;
				}
				Optional<DuplicatePaymentCaptured.Cause> settled = settledAlready(intent);
				attempt.recordConfirmation(now());
				TransitionResult<PaymentAttemptStatus, PaymentAttemptEvent> result = applyAttempt(attempt,
						settled.isPresent() ? PaymentAttemptEvent.CONFIRM_DUPLICATE_SUCCESS
								: PaymentAttemptEvent.CONFIRM_SUCCESS,
						gateway, new PaymentAttemptLifecycle.Context(settled.isPresent()), "verified with " + gatewayId);
				for (SideEffect sideEffect : result.sideEffects()) {
					attemptSideEffect(sideEffect, intent, attempt, gateway,
							settled.orElse(DuplicatePaymentCaptured.Cause.INTENT_ALREADY_PAID));
				}
			}
			case FAILED -> {
				if (status == PaymentAttemptStatus.CREATED || status == PaymentAttemptStatus.PENDING) {
					attempt.recordFailure(answer.failureCode());
					applyAttempt(attempt, PaymentAttemptEvent.CONFIRM_FAILURE, gateway,
							PaymentAttemptLifecycle.Context.NONE, "verified with " + gatewayId);
				}
				else if (status == PaymentAttemptStatus.SUCCEEDED || status == PaymentAttemptStatus.DUPLICATE) {
					// A reversal or chargeback after the success: not handled here (reconciliation, P1.D4).
					log.warn("Gateway {} now reports confirmed payment attempt {} ({}) failed: a reversal, left for "
							+ "reconciliation", gatewayId, attemptId, status);
				}
			}
			case NOT_FOUND -> {
				Instant graceEnds = finalVerifyDue(attempt.getCustomerActionExpiresAt(),
						BillingPeriods.micros(Objects.requireNonNull(attempt.getCreatedAt())));
				if (finalTry && status.awaitsCustomer() && !now().isBefore(graceEnds)) {
					applyAttempt(attempt, PaymentAttemptEvent.CONFIRM_NOT_FOUND, PAYMENTS,
							new PaymentAttemptLifecycle.Context(false, true), "not found at " + gatewayId);
				}
				else if (finalTry && !attempt.getStatus().isFinal()) {
					stillNotFinal(attempt, gatewayId);
				}
				// Otherwise not known at the gateway yet: nothing to change.
			}
			case PENDING -> {
				// Not finished: nothing to change.
				if (finalTry) {
					stillNotFinal(attempt, gatewayId);
				}
			}
		}
	}

	/**
	 * The attempt's last verify call found it still not final: support settles it with the gateway.
	 * OPEN-QUESTION (P1.D0-C, https://github.com/zekariass/home-service/pull/57, follow-up "an operations
	 * queue"): the queue is not built; the attempt is logged, by ID only, and stays as it is.
	 */
	private void stillNotFinal(PaymentAttemptEntity attempt, String gatewayId) {
		log.warn("Payment attempt {} ({}) is still not final at {} after its last verify call: for the operations "
				+ "queue", attempt.id(), attempt.getStatus(), gatewayId);
	}

	/**
	 * Whether what the intent pays is settled already: another attempt paid the intent, or one of its
	 * invoices was paid in full another way since it was raised (by another intent, or by finance). A
	 * success then is a duplicate, for a refund. An invoice that changed otherwise (voided, credited,
	 * partly paid) is not a duplicate: the payment succeeds and billing's refusal to allocate it leaves
	 * it to finance ({@link #allocate}), since only part of it may have to go back.
	 */
	private Optional<DuplicatePaymentCaptured.Cause> settledAlready(PaymentIntentEntity intent) {
		if (intent.getStatus().isPaid()) {
			return Optional.of(DuplicatePaymentCaptured.Cause.INTENT_ALREADY_PAID);
		}
		for (PaymentIntentInvoiceEntity share : this.intentInvoices.findByIntentIdOrderByInvoiceId(intent.id())) {
			if (this.invoices.get(share.getInvoiceId()).status() == InvoiceStatus.PAID
					|| this.intentInvoices.countOtherIntentsIn(share.getInvoiceId(), intent.id(),
							List.of(PaymentIntentStatus.PAID, PaymentIntentStatus.ALLOCATED)) > 0) {
				return Optional.of(DuplicatePaymentCaptured.Cause.INVOICES_ALREADY_SETTLED);
			}
		}
		return Optional.empty();
	}

	private void attemptSideEffect(SideEffect sideEffect, PaymentIntentEntity intent, PaymentAttemptEntity attempt,
			Actor gateway, DuplicatePaymentCaptured.Cause duplicateCause) {
		if (sideEffect.equals(PaymentAttemptLifecycle.PAY_INTENT)) {
			intent.recordPaidBy(attempt.id(), Objects.requireNonNull(attempt.getConfirmedAt()));
			applyIntent(intent, PaymentIntentEvent.PAY, gateway, "attempt " + attempt.id());
		}
		else if (sideEffect.equals(PaymentAttemptLifecycle.REPORT_DUPLICATE)) {
			log.warn("Payment attempt {} of intent {} succeeded for something already settled ({}): the customer "
					+ "paid twice", attempt.id(), intent.id(), duplicateCause);
			this.events.publishEvent(new DuplicatePaymentCaptured(UuidV7.next(), MarketScope.require(), intent.id(),
					attempt.id(), attempt.getGateway(), duplicateCause));
		}
		else {
			throw new IllegalStateException("Unknown side effect " + sideEffect);
		}
	}

	// --- Expiry and allocation ---

	/** The expiry timer fired: an intent still open expires. Pending attempts can still pay it. */
	@Transactional
	void expire(UUID intentId) {
		this.intents.lockById(intentId).ifPresent(intent -> {
			if (intent.getStatus() == PaymentIntentStatus.OPEN && !now().isBefore(intent.getExpiresAt())) {
				applyIntent(intent, PaymentIntentEvent.EXPIRE, PAYMENTS, null);
			}
		});
	}

	/**
	 * Allocates a paid intent's payment to its invoices (after the success commits, from
	 * {@link PaymentListeners}), in one transaction with the intent's {@code ALLOCATE}. If billing
	 * refuses (an invoice was settled, voided or credited in the meantime), the intent becomes
	 * {@code ALLOCATION_REFUSED} with the reason, and {@link PaymentAllocationRefused} tells finance.
	 * Repeating it is harmless: billing's allocation is idempotent per payment.
	 * <p>
	 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 7): what finance does with a refused
	 * allocation (allocate elsewhere, refund) is not decided.
	 */
	void allocate(UUID intentId) {
		requireNoTransaction();
		try {
			transactionally(() -> allocateNow(intentId));
		}
		catch (BillingRefusedException refused) {
			transactionally(() -> refuseAllocation(intentId, refused.reason().name()));
		}
		catch (DataIntegrityViolationException concurrent) {
			// Billing makes a concurrent repeat wait and answers it as idempotent (one receipt per
			// payment), and the intent's lock serialises this module's own calls. Should a unique key be
			// hit anyway, read again: the repeat then finds the payment allocated.
			transactionally(() -> allocateNow(intentId));
		}
	}

	private void allocateNow(UUID intentId) {
		PaymentIntentEntity intent = lockedIntent(intentId);
		if (intent.getStatus() != PaymentIntentStatus.PAID) {
			return;
		}
		UUID paymentId = Objects.requireNonNull(intent.getPaidAttemptId());
		List<PaymentToAllocate.Share> shares = this.intentInvoices.findByIntentIdOrderByInvoiceId(intentId)
			.stream()
			.map(share -> new PaymentToAllocate.Share(share.getInvoiceId(), share.getAmount()))
			.toList();
		Actor gateway = Actor.gateway(attempt(paymentId).getGateway());
		this.invoices.allocatePayment(new PaymentToAllocate(paymentId, intent.getAmount(), shares), gateway, SOURCE);
		applyIntent(intent, PaymentIntentEvent.ALLOCATE, PAYMENTS, "payment " + paymentId);
	}

	private void refuseAllocation(UUID intentId, String reason) {
		PaymentIntentEntity intent = lockedIntent(intentId);
		if (intent.getStatus() == PaymentIntentStatus.PAID) {
			log.warn("Billing refused to allocate the payment of intent {}: {}", intentId, reason);
			intent.recordAllocationRefusal(reason);
			applyIntent(intent, PaymentIntentEvent.REFUSE_ALLOCATION, PAYMENTS, reason);
			this.events.publishEvent(new PaymentAllocationRefused(UuidV7.next(), MarketScope.require(), intentId,
					Objects.requireNonNull(intent.getPaidAttemptId()), reason));
		}
	}

	// --- Reads ---

	/**
	 * A payment intent with its invoices.
	 * @throws PaymentIntentNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public PaymentIntentView get(UUID intentId) {
		MarketScope.require();
		return intentView(
				this.intents.findById(intentId).orElseThrow(() -> new PaymentIntentNotFoundException(intentId)));
	}

	/** An intent's attempts, oldest first. */
	@Transactional(readOnly = true)
	public List<PaymentAttemptView> attempts(UUID intentId) {
		get(intentId);
		return this.attempts.findByIntentIdOrderByCreatedAtAscIdAsc(intentId).stream().map(this::attemptView).toList();
	}

	/**
	 * A payment attempt.
	 * @throws PaymentAttemptNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public PaymentAttemptView getAttempt(UUID attemptId) {
		return attemptView(attempt(attemptId));
	}

	/** An intent's status history, from its creation. */
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> history(UUID intentId) {
		get(intentId);
		return this.history.timeline(MarketScope.require(), PaymentRecords.PAYMENT_INTENT, intentId);
	}

	// --- Transitions ---

	TransitionResult<PaymentAttemptStatus, PaymentAttemptEvent> applyAttempt(PaymentAttemptEntity attempt,
			PaymentAttemptEvent event, Actor actor, PaymentAttemptLifecycle.Context context, @Nullable String reason) {
		TransitionResult<PaymentAttemptStatus, PaymentAttemptEvent> result = PaymentAttemptLifecycle.TABLE
			.apply(attempt.getStatus(), event, actor, context);
		attempt.moveTo(result.to());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(PaymentRecords.PAYMENT_ATTEMPT, attempt.id(), marketId, result, SOURCE, reason,
				now());
		this.events.publishEvent(new PaymentAttemptStatusChanged(UuidV7.next(), marketId, attempt.getIntentId(),
				attempt.id(), result.from(), result.to(), result.event()));
		return result;
	}

	/** Applies an event of the intent table, with its history, side effects and event. */
	TransitionResult<PaymentIntentStatus, PaymentIntentEvent> applyIntent(PaymentIntentEntity intent,
			PaymentIntentEvent event, Actor actor, @Nullable String reason) {
		TransitionResult<PaymentIntentStatus, PaymentIntentEvent> result = PaymentIntentLifecycle.TABLE
			.apply(intent.getStatus(), event, actor, PaymentIntentLifecycle.Context.NONE);
		intent.moveTo(result.to());
		if (result.to() != PaymentIntentStatus.OPEN) {
			// No longer open: its invoices may get another intent.
			closeShares(intent.id());
		}
		UUID marketId = MarketScope.require();
		this.history.recordTransition(PaymentRecords.PAYMENT_INTENT, intent.id(), marketId, result, SOURCE, reason,
				now());
		for (SideEffect sideEffect : result.sideEffects()) {
			intentSideEffect(sideEffect, intent, actor);
		}
		this.events.publishEvent(new PaymentIntentStatusChanged(UuidV7.next(), marketId, intent.id(), result.from(),
				result.to(), result.event()));
		return result;
	}

	private void intentSideEffect(SideEffect sideEffect, PaymentIntentEntity intent, Actor actor) {
		UUID paymentId = intent.getPaidAttemptId();
		if (paymentId == null) {
			throw new IllegalStateException("Side effect " + sideEffect + " needs a paid intent");
		}
		if (sideEffect.equals(PaymentIntentLifecycle.CANCEL_EXPIRY)) {
			this.timers.cancel(TimerTarget.of(PaymentRecords.PAYMENT_INTENT, intent.id()), EXPIRE_ACTION);
		}
		else if (sideEffect.equals(PaymentIntentLifecycle.POST_PAYMENT_RECEIVED)) {
			// OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open question 1; P0.27 open question 3; decision D6): the
			// ledger's payment-received credits the whole receipt to platform revenue, with no output-tax
			// line until VAT treatment is decided. Posted as it is; VAT must be settled before live money.
			this.ledger.recordPaymentReceived(LedgerReference.of(PaymentRecords.PAYMENT, paymentId), intent.getAmount(),
					actor);
		}
		else if (sideEffect.equals(PaymentIntentLifecycle.ALLOCATE_PAYMENT)) {
			List<UUID> invoiceIds = this.intentInvoices.findByIntentIdOrderByInvoiceId(intent.id())
				.stream()
				.map(PaymentIntentInvoiceEntity::getInvoiceId)
				.toList();
			this.events.publishEvent(new PaymentSucceeded(UuidV7.next(), MarketScope.require(), intent.id(), paymentId,
					actor.id(), invoiceIds));
		}
		else {
			throw new IllegalStateException("Unknown side effect " + sideEffect);
		}
	}

	// --- Helpers ---

	/** Customers pay only their own invoices; providers and gateways start nothing. */
	private static void requireMayPay(Actor actor, UUID payerCustomerId) {
		boolean allowed = switch (actor.type()) {
			case STAFF, SYSTEM -> true;
			case CUSTOMER -> actor.id().equals(payerCustomerId.toString());
			default -> false;
		};
		if (!allowed) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.ACTOR_NOT_ALLOWED,
					"Only the payer, staff or the system pay an invoice");
		}
	}

	String marketCode() {
		UUID marketId = MarketScope.require();
		return this.router.marketCode(marketId)
			.orElseThrow(() -> new PaymentRefusedException(PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE,
					"Payments are not configured for this market"));
	}

	private void closeShares(UUID intentId) {
		this.intentInvoices.findByIntentIdOrderByInvoiceId(intentId)
			.stream()
			.filter(PaymentIntentInvoiceEntity::isOpen)
			.forEach(PaymentIntentInvoiceEntity::close);
	}

	PaymentIntentEntity lockedIntent(UUID intentId) {
		MarketScope.require();
		return this.intents.lockById(intentId).orElseThrow(() -> new PaymentIntentNotFoundException(intentId));
	}

	PaymentAttemptEntity lockedAttempt(UUID attemptId) {
		return this.attempts.lockById(attemptId).orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
	}

	private PaymentAttemptEntity attempt(UUID attemptId) {
		MarketScope.require();
		return this.attempts.findById(attemptId).orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
	}

	private PaymentIntentView intentView(PaymentIntentEntity intent) {
		List<PaymentIntentView.InvoiceShare> shares = this.intentInvoices.findByIntentIdOrderByInvoiceId(intent.id())
			.stream()
			.map(share -> new PaymentIntentView.InvoiceShare(share.getInvoiceId(), share.getAmount()))
			.toList();
		return new PaymentIntentView(intent.id(), intent.getStatus(), intent.getPayerCustomerId(), intent.getAmount(),
				intent.getExpiresAt(), intent.getPaidAttemptId(), intent.getPaidAt(), intent.getAllocationRefusal(),
				shares, intent.getVersion());
	}

	private PaymentAttemptView attemptView(PaymentAttemptEntity attempt) {
		return new PaymentAttemptView(attempt.id(), attempt.getIntentId(), attempt.getStatus(), attempt.getMethod(),
				attempt.getGateway(), attempt.getIdempotencyKey(), attempt.getGatewayTransactionId(),
				(attempt.getCheckoutUrl() != null) ? URI.create(attempt.getCheckoutUrl()) : null,
				attempt.getFailureCode(), attempt.getConfirmedAt(), Objects.requireNonNull(attempt.getCreatedAt()),
				attempt.getVersion());
	}

	static void requireNoTransaction() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalTransactionStateException(
					"Payment steps that call a gateway run outside a transaction, so no lock is held during the call");
		}
	}

	private <T> T inTransaction(Supplier<T> work) {
		return Objects.requireNonNull(this.transactions.execute(status -> work.get()));
	}

	private void transactionally(Runnable work) {
		this.transactions.executeWithoutResult(status -> work.run());
	}

	private <T> T inReadOnlyTransaction(Supplier<T> work) {
		return Objects.requireNonNull(this.readOnly.execute(status -> work.get()));
	}

	Instant now() {
		return BillingPeriods.micros(this.clock.instant());
	}

	/** An attempt as committed, and what calling its gateway needs. */
	record Dispatch(UUID attemptId, PaymentAttemptStatus status, String gateway, String method, String marketCode,
			Money amount) {

	}

	/** What verifying an attempt needs. */
	private record Verifiable(String gateway, @Nullable String gatewayTransactionId, String marketCode) {

	}

}
