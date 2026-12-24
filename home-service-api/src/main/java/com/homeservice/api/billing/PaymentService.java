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
 * <b>One success per intent.</b> A confirmation locks the intent, then the attempt. The first
 * confirmed success pays the intent; a second one becomes {@link PaymentAttemptStatus#DUPLICATE}
 * ({@link DuplicatePaymentCaptured}). The database's partial unique index refuses a second
 * succeeded attempt even if that locking were bypassed.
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
	 * @param actor the payer, staff or the system
	 * @throws InvoiceNotFoundException if the market has no such invoice
	 * @throws PaymentRefusedException without invoices, for an invoice that takes no payment or owes
	 * nothing, for invoices of different payers or currencies, or for another customer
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
		CurrencyDefinition currency = this.currencies.require(payable.getFirst().currency());
		Money amount = payable.stream().map(InvoiceView::balance).reduce(Money::plus).orElseThrow();
		Instant now = now();
		PaymentIntentEntity intent = this.intents
			.save(new PaymentIntentEntity(payer, amount, currency, now.plus(this.properties.intentLifetime())));
		for (InvoiceView invoice : payable) {
			this.intentInvoices
				.save(new PaymentIntentInvoiceEntity(intent.id(), invoice.id(), invoice.balance(), currency));
		}
		this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_INTENT, intent.id(), marketId,
				intent.getStatus(), "CREATE", actor, source, null, now));
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(PaymentRecords.PAYMENT_INTENT, intent.id()), EXPIRE_ACTION, intent.getExpiresAt())
			.withIdempotencyKey(EXPIRE_ACTION + ":" + intent.id()));
		return intentView(intent);
	}

	// --- Attempts ---

	/**
	 * Starts an attempt to pay an intent with a payment method (Design §10.1 step 3), or returns the
	 * attempt already started with this idempotency key. The gateway is asked only after the attempt
	 * is committed, outside any transaction. The returned attempt is {@code PENDING} with the
	 * gateway's checkout URL (or none, for a prompt on the customer's phone), or {@code FAILED} if the
	 * gateway refused.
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
	public PaymentAttemptView startAttempt(UUID intentId, String method, String idempotencyKey, Actor actor,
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
		PaymentGateway gateway = this.router.gateway(dispatch.gateway())
			.orElseThrow(() -> new IllegalStateException("No adapter for gateway " + dispatch.gateway()));
		GatewayCheckout checkout;
		try {
			checkout = gateway.createPayment(new GatewayPaymentRequest(dispatch.marketCode(), dispatch.attemptId(),
					dispatch.attemptId().toString(), method, dispatch.amount()));
		}
		catch (GatewayException failed) {
			if (!failed.definitive()) {
				throw new PaymentGatewayUnavailableException(
						"Gateway " + gateway.id() + " did not start attempt " + dispatch.attemptId(), failed);
			}
			return inTransaction(() -> refuseDispatch(dispatch.attemptId(), failed.code()));
		}
		catch (RuntimeException unknown) {
			throw new PaymentGatewayUnavailableException(
					"Gateway " + gateway.id() + " did not start attempt " + dispatch.attemptId(), unknown);
		}
		return inTransaction(() -> recordDispatch(dispatch.attemptId(), checkout));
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
			return dispatch(existing.get(), intent);
		}
		Instant now = now();
		if (intent.getStatus() != PaymentIntentStatus.OPEN || !now.isBefore(intent.getExpiresAt())) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.INTENT_NOT_OPEN,
					"Payment intent " + intentId + " is " + intent.getStatus());
		}
		if (this.attempts.countByIntentId(intentId) >= this.properties.maxAttemptsPerIntent()) {
			throw new PaymentRefusedException(PaymentRefusedException.Reason.TOO_MANY_ATTEMPTS,
					"Payment intent " + intentId + " has had all its attempts");
		}
		String marketCode = marketCode();
		PaymentGateway gateway = this.router.route(marketCode, method)
			.orElseThrow(() -> new PaymentRefusedException(PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE,
					"Market " + marketCode + " offers no payment method " + method));
		PaymentAttemptEntity attempt = this.attempts
			.save(new PaymentAttemptEntity(intentId, method, gateway.id(), idempotencyKey));
		this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_ATTEMPT, attempt.id(),
				MarketScope.require(), attempt.getStatus(), "START", actor, source, null, now));
		return dispatch(attempt, intent);
	}

	private Dispatch dispatch(PaymentAttemptEntity attempt, PaymentIntentEntity intent) {
		return new Dispatch(attempt.id(), attempt.getStatus(), attempt.getGateway(), marketCode(), intent.getAmount());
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

	private void requestVerification(PaymentAttemptEntity attempt, String cause) {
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
		transactionally(() -> applyVerification(attemptId, gateway.id(), answer));
	}

	/** Applies a verify answer, with the intent and then the attempt locked. */
	void applyVerification(UUID attemptId, String gatewayId, GatewayVerification answer) {
		UUID intentId = attempt(attemptId).getIntentId();
		PaymentIntentEntity intent = lockedIntent(intentId);
		PaymentAttemptEntity attempt = lockedAttempt(attemptId);
		Actor gateway = Actor.gateway(gatewayId);
		attempt.recordGatewayTransaction(answer.gatewayTransactionId());
		PaymentAttemptStatus status = attempt.getStatus();
		switch (answer.status()) {
			case SUCCEEDED -> {
				if (status == PaymentAttemptStatus.SUCCEEDED || status == PaymentAttemptStatus.DUPLICATE) {
					return;
				}
				if (answer.amount() == null || !answer.amount().equals(intent.getAmount())) {
					// Never accept a success for another amount; reconciliation (P1.D4) shows it.
					log.warn("Gateway {} reports payment attempt {} succeeded for another amount than its intent; "
							+ "left unconfirmed for reconciliation", gatewayId, attemptId);
					return;
				}
				boolean intentPaid = intent.getStatus().isPaid();
				attempt.recordConfirmation(now());
				TransitionResult<PaymentAttemptStatus, PaymentAttemptEvent> result = applyAttempt(attempt,
						intentPaid ? PaymentAttemptEvent.CONFIRM_DUPLICATE_SUCCESS : PaymentAttemptEvent.CONFIRM_SUCCESS,
						gateway, new PaymentAttemptLifecycle.Context(intentPaid), "verified with " + gatewayId);
				for (SideEffect sideEffect : result.sideEffects()) {
					attemptSideEffect(sideEffect, intent, attempt, gateway);
				}
			}
			case FAILED -> {
				if (status == PaymentAttemptStatus.CREATED || status == PaymentAttemptStatus.PENDING) {
					attempt.recordFailure(answer.failureCode());
					applyAttempt(attempt, PaymentAttemptEvent.CONFIRM_FAILURE, gateway,
							PaymentAttemptLifecycle.Context.NONE, "verified with " + gatewayId);
				}
			}
			case PENDING, NOT_FOUND -> {
				// Not finished, or not known at the gateway yet: nothing to change.
			}
		}
	}

	private void attemptSideEffect(SideEffect sideEffect, PaymentIntentEntity intent, PaymentAttemptEntity attempt,
			Actor gateway) {
		if (sideEffect.equals(PaymentAttemptLifecycle.PAY_INTENT)) {
			intent.recordPaidBy(attempt.id(), Objects.requireNonNull(attempt.getConfirmedAt()));
			applyIntent(intent, PaymentIntentEvent.PAY, gateway, "attempt " + attempt.id());
		}
		else if (sideEffect.equals(PaymentAttemptLifecycle.REPORT_DUPLICATE)) {
			log.warn("Payment attempt {} succeeded after its intent {} was already paid: the customer paid twice",
					attempt.id(), intent.id());
			this.events.publishEvent(new DuplicatePaymentCaptured(UuidV7.next(), MarketScope.require(), intent.id(),
					attempt.id(), attempt.getGateway()));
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
	 * {@code ALLOCATION_REFUSED} with the reason, for finance. Repeating it is harmless: billing's
	 * allocation is idempotent per payment.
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

	private String marketCode() {
		UUID marketId = MarketScope.require();
		return this.router.marketCode(marketId)
			.orElseThrow(() -> new PaymentRefusedException(PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE,
					"Payments are not configured for this market"));
	}

	private PaymentIntentEntity lockedIntent(UUID intentId) {
		MarketScope.require();
		return this.intents.lockById(intentId).orElseThrow(() -> new PaymentIntentNotFoundException(intentId));
	}

	private PaymentAttemptEntity lockedAttempt(UUID attemptId) {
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

	private static void requireNoTransaction() {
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

	private Instant now() {
		return BillingPeriods.micros(this.clock.instant());
	}

	/** An attempt as committed, and what calling its gateway needs. */
	private record Dispatch(UUID attemptId, PaymentAttemptStatus status, String gateway, String marketCode,
			Money amount) {

	}

	/** What verifying an attempt needs. */
	private record Verifiable(String gateway, @Nullable String gatewayTransactionId, String marketCode) {

	}

}
