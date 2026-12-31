package com.homeservice.api.billing;

import java.math.BigDecimal;
import java.net.URI;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.billing.payment.PaymentGatewayRouter;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.PaymentRateLimiter;
import com.homeservice.api.billing.payment.PaymentSecrets;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptEntity;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIdempotencyKeyEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIdempotencyKeyRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIntentInvoiceEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIntentInvoiceRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentRepository;
import com.homeservice.api.billing.persistence.InvoiceEntity;
import com.homeservice.api.markets.InvalidPhoneNumberException;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.markets.PhoneNumberService;
import com.homeservice.api.markets.PhoneNumberView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The checkout of one invoice (Design §6.2, §10.1, §10.5; contract {@code billing.yaml}, "CHECKOUT
 * STATE" and "RETRY, CHANGE OF METHOD AND NO DUPLICATE CHARGES"): what it owes, the market's methods
 * for that amount, the payment in progress, and starting an attempt without a duplicate charge. The
 * signed-in payer uses the public methods here; payment links use the same checkout through
 * {@link PaymentLinkService}.
 * <p>
 * <b>One invoice per checkout.</b> A checkout raises and pays single-invoice intents only, through
 * {@link PaymentService}. An invoice an open multi-invoice intent holds is not payable here.
 * <p>
 * <b>No duplicate charges.</b> Starts for one invoice are serialised (a transaction-scoped advisory
 * lock on the invoice), so two starts never both see "nothing in progress". An Idempotency-Key
 * belongs to the caller (the customer or the link) and the operation, not to an intent: it resolves
 * to the original attempt whichever intent is current, with an HMAC fingerprint of the request, so
 * a retry never starts a second charge. A start while an earlier attempt still awaits the customer
 * is refused with {@code earlier-payment-awaiting} unless acknowledged; an acknowledged start first
 * verifies each such attempt afresh at the gateway. One success per intent stays the payment core's
 * guard.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's {@link MarketScope}. The starts call the
 * gateway, so they run outside any transaction and use their own short ones.
 * <p>
 * <b>Discounts</b> (contract promotions.yaml, "ATTEMPT START ORDER"; Plan P1.Q1). What the checkout
 * asks for, {@code amountToPay}, is the invoice's balance less its held discounts
 * ({@link CheckoutDiscountSource}, a plain read); methods, the attempt budget and the expected
 * amount are judged against it. A start commits the held discounts as credit notes after every
 * check that can refuse it (and after a {@code VerifyFirst} round, which commits nothing of them),
 * reads the invoice again, and then reuses an open intent only if it pays exactly what the invoice
 * owes after the credit notes; otherwise it cancels that intent and raises a new one. Without held
 * discounts a start is exactly as before.
 */
@Service
public class CheckoutService {

	/** The operation an attempt start's Idempotency-Key is scoped to. */
	static final String START_OPERATION = "start-payment-attempt";

	/** The source recorded for a signed-in payer's starts. */
	static final String SIGNED_IN_SOURCE = "checkout";

	/** How many rounds of fresh verify calls an acknowledged start makes before it gives up. */
	private static final int MAX_VERIFY_ROUNDS = 3;

	private static final Duration PROMPT_WINDOW = Duration.ofHours(1);

	private static final Actor CHECKOUT = Actor.system("billing-checkout");

	private final PaymentService payments;

	private final InvoiceService invoices;

	private final PaymentIntentRepository intents;

	private final PaymentIntentInvoiceRepository intentInvoices;

	private final PaymentAttemptRepository attempts;

	private final PaymentIdempotencyKeyRepository keys;

	private final PaymentGatewayRouter router;

	private final PaymentProperties properties;

	private final PaymentSecrets secrets;

	private final PaymentRateLimiter limiter;

	private final PhoneNumberService phoneNumbers;

	private final MarketService markets;

	private final JdbcClient jdbc;

	private final EntityManager entityManager;

	private final TransactionTemplate transactions;

	private final TransactionTemplate readOnly;

	/** Resolved when used: the promotions module's source depends on billing's published services. */
	private final ObjectProvider<CheckoutDiscountSource> discountSources;

	CheckoutService(PaymentService payments, InvoiceService invoices, PaymentIntentRepository intents,
			PaymentIntentInvoiceRepository intentInvoices, PaymentAttemptRepository attempts,
			PaymentIdempotencyKeyRepository keys, PaymentGatewayRouter router, PaymentProperties properties,
			PaymentSecrets secrets, PaymentRateLimiter limiter, PhoneNumberService phoneNumbers, MarketService markets,
			JdbcClient jdbc, EntityManager entityManager, PlatformTransactionManager transactionManager,
			ObjectProvider<CheckoutDiscountSource> discountSources) {
		this.payments = payments;
		this.invoices = invoices;
		this.intents = intents;
		this.intentInvoices = intentInvoices;
		this.attempts = attempts;
		this.keys = keys;
		this.router = router;
		this.properties = properties;
		this.secrets = secrets;
		this.limiter = limiter;
		this.phoneNumbers = phoneNumbers;
		this.markets = markets;
		this.jdbc = jdbc;
		this.entityManager = entityManager;
		this.transactions = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
		this.discountSources = discountSources;
	}

	// --- Payment methods ---

	/**
	 * The payment methods an active market offers, in display order, from its configuration (Design
	 * §10.2, §10.3). Needs no market scope.
	 * @throws com.homeservice.api.markets.MarketNotFoundException if no active market has this code
	 */
	public List<PaymentMethodView> methods(String marketCode) {
		MarketView market = this.markets.getActiveMarket(marketCode);
		return methodsOf(market.code(), market.defaultCurrency().code(), null);
	}

	/**
	 * The market's methods that have a gateway adapter, and, for an amount, those that take it: a
	 * method's limits are in the market's currency, so a method with limits takes no amount in
	 * another currency.
	 */
	List<PaymentMethodView> methodsOf(String marketCode, String marketCurrency, @Nullable Money amount) {
		PaymentProperties.MarketPayments market = this.properties.markets().get(marketCode);
		if (market == null) {
			return List.of();
		}
		List<PaymentMethodView> methods = new ArrayList<>();
		market.methods().forEach((code, method) -> {
			if (this.router.route(marketCode, code).isEmpty() || (amount != null && !takes(method, marketCurrency, amount))) {
				return;
			}
			methods.add(new PaymentMethodView(code, method.group(),
					method.names()
						.entrySet()
						.stream()
						.map(name -> new PaymentMethodView.Name(name.getKey(), name.getValue()))
						.toList(),
					method.iconUrl(), method.customerAction(), method.requiresPhoneNumber(),
					method.customerActionTimeout(), limit(method.minimumAmount(), marketCurrency),
					limit(method.maximumAmount(), marketCurrency)));
		});
		return methods;
	}

	private static boolean takes(PaymentProperties.Method method, String marketCurrency, Money amount) {
		if (method.minimumAmount() == null && method.maximumAmount() == null) {
			return true;
		}
		return amount.currency().equals(marketCurrency) && method.takes(amount.amount());
	}

	private static @Nullable Money limit(@Nullable BigDecimal amount, String currency) {
		return (amount != null) ? Money.of(amount, currency) : null;
	}

	// --- The signed-in payer ---

	/**
	 * The checkout of one of the customer's invoices. Reading changes nothing.
	 * @param customerId the signed-in customer's account ID
	 * @throws InvoiceNotFoundException if the market has no such invoice, it is a draft, or the
	 * customer is not its payer
	 * @throws PaymentRequestsThrottledException if the customer sent too many requests
	 */
	public CheckoutView checkout(UUID invoiceId, UUID customerId) {
		inReadOnlyTransaction(() -> payersInvoice(invoiceId, customerId));
		this.limiter.acquire(PaymentRateLimiter.Limit.CUSTOMER, customerId.toString());
		return inReadOnlyTransaction(() -> checkoutOf(payersInvoice(invoiceId, customerId), Viewer.SIGNED_IN));
	}

	/**
	 * Starts an attempt to pay one of the customer's invoices with a method, or answers with the
	 * attempt this Idempotency-Key started (contract {@code startMyPaymentAttempt}). Outside any
	 * transaction: the attempt is committed before the gateway is asked.
	 * @param idempotencyKey the customer's key for this request
	 * @throws InvoiceNotFoundException if the market has no such invoice, it is a draft, or the
	 * customer is not its payer
	 * @throws PaymentCheckoutConflictException, EarlierPaymentAwaitingException,
	 * PaymentIdempotencyKeyReusedException, PaymentInvalidInputException,
	 * PaymentRequestsThrottledException, PaymentGatewayUnavailableException as the contract orders them
	 */
	public AttemptProgressView startAttempt(UUID invoiceId, UUID customerId, String idempotencyKey,
			PaymentAttemptRequest request) {
		PaymentService.requireNoTransaction();
		inReadOnlyTransaction(() -> payersInvoice(invoiceId, customerId));
		this.limiter.acquire(PaymentRateLimiter.Limit.CUSTOMER, customerId.toString());
		Caller caller = new Caller("customer:" + customerId, Actor.customer(customerId.toString()), SIGNED_IN_SOURCE,
				null);
		return start(caller, invoiceId, idempotencyKey, request, Viewer.SIGNED_IN, () -> {
		});
	}

	/**
	 * One of the customer's attempts and its checkout's state, to follow it. A read of an attempt that
	 * is not final asks for a verify call, at most one per attempt per
	 * {@code checkout.verify-interval}; it never waits for the gateway.
	 * @throws PaymentAttemptNotFoundException if the market has no such attempt on an invoice the
	 * customer pays
	 */
	public AttemptProgressView attempt(UUID attemptId, UUID customerId) {
		inReadOnlyTransaction(() -> payersAttempt(attemptId, customerId));
		this.limiter.acquire(PaymentRateLimiter.Limit.CUSTOMER, customerId.toString());
		AttemptProgressView progress = progress(attemptId, Viewer.SIGNED_IN);
		askForVerification(progress, "poll");
		return progress;
	}

	/**
	 * The customer came back from the gateway's hosted page: asks for a verify call (merged with any
	 * already asked for) and changes nothing else. Idempotent.
	 * @throws PaymentAttemptNotFoundException if the market has no such attempt on an invoice the
	 * customer pays
	 */
	public AttemptProgressView recordReturn(UUID attemptId, UUID customerId) {
		inReadOnlyTransaction(() -> payersAttempt(attemptId, customerId));
		this.limiter.acquire(PaymentRateLimiter.Limit.CUSTOMER, customerId.toString());
		AttemptProgressView progress = progress(attemptId, Viewer.SIGNED_IN);
		askForVerification(progress, "customer-return");
		return progress;
	}

	/**
	 * Whether a discount may be held on or removed from the invoice now (contract promotions.yaml,
	 * "WHERE A DISCOUNT APPEARS"): no attempt of it is still not final, no combined payment holds it,
	 * and no confirmed payment is being allocated to it. A plain read, with no lock shared with an
	 * attempt start: a best-effort check, as the contract describes. Works in the caller's market.
	 * @throws InvoiceNotFoundException if the market has no such invoice
	 */
	public boolean acceptsDiscountChanges(UUID invoiceId) {
		return inReadOnlyTransaction(() -> {
			MarketScope.require();
			Snapshot snapshot = snapshot(this.invoices.get(invoiceId));
			return !snapshot.combinedOpen() && !snapshot.paymentBeingAllocated() && snapshot.notFinal().isEmpty();
		});
	}

	private InvoiceView payersInvoice(UUID invoiceId, UUID customerId) {
		MarketScope.require();
		InvoiceView invoice = this.invoices.get(invoiceId);
		if (invoice.status() == InvoiceStatus.DRAFT || !invoice.payerCustomerId().equals(customerId)) {
			throw new InvoiceNotFoundException(invoiceId);
		}
		return invoice;
	}

	private PaymentAttemptEntity payersAttempt(UUID attemptId, UUID customerId) {
		MarketScope.require();
		PaymentAttemptEntity attempt = this.attempts.findById(attemptId)
			.orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
		PaymentIntentEntity intent = this.intents.findById(attempt.getIntentId()).orElseThrow();
		if (!intent.getPayerCustomerId().equals(customerId) || singleInvoiceOf(intent.id()).isEmpty()) {
			throw new PaymentAttemptNotFoundException(attemptId);
		}
		return attempt;
	}

	// --- The checkout, for any viewer ---

	/** The invoice's checkout as the viewer sees it, in the caller's read transaction. */
	CheckoutView checkoutOf(InvoiceView invoice, Viewer viewer) {
		Snapshot snapshot = snapshot(invoice);
		Map<UUID, PaymentIntentEntity> byId = snapshot.intentsById();
		Money amountToPay = amountToPay(invoice, heldDiscounts(invoice));
		Situation situation = situation(snapshot, viewer, amountToPay);
		PaymentIntentEntity current = snapshot.current();
		return new CheckoutView(this.payments.marketCode(), invoice, situation.state(), situation.notPayableReason(),
				situation.payNow() ? amountToPay : null,
				(current != null) ? new CheckoutView.Intent(current.id(), current.getStatus(), current.getAmount(),
						current.getExpiresAt(), current.getPaidAt()) : null,
				snapshot.shown().stream().map(attempt -> attemptView(attempt, byId.get(attempt.getIntentId()), viewer)).toList(),
				situation.payNow() ? situation.methods() : List.of(), snapshot.underReview(), false,
				(situation.state() == CheckoutState.IN_PROGRESS) ? this.properties.checkout().pollAfter() : null);
	}

	/**
	 * The attempt and its checkout's state as the viewer sees it, in a read transaction of its own.
	 * @throws PaymentAttemptNotFoundException if the market has no such attempt
	 */
	AttemptProgressView progress(UUID attemptId, Viewer viewer) {
		return inReadOnlyTransaction(() -> {
			MarketScope.require();
			PaymentAttemptEntity attempt = this.attempts.findById(attemptId)
				.orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
			PaymentIntentEntity intent = this.intents.findById(attempt.getIntentId()).orElseThrow();
			UUID invoiceId = singleInvoiceOf(intent.id()).orElseThrow(() -> new PaymentAttemptNotFoundException(attemptId));
			InvoiceView invoice = this.invoices.get(invoiceId);
			Situation situation = situation(snapshot(invoice), viewer, amountToPay(invoice, heldDiscounts(invoice)));
			return new AttemptProgressView(attemptView(attempt, intent, viewer), situation.state(),
					attempt.getStatus().isFinal() ? null : this.properties.checkout().pollAfter());
		});
	}

	/** The invoice an attempt is on, if its intent pays exactly one. */
	Optional<UUID> invoiceOf(PaymentAttemptEntity attempt) {
		return singleInvoiceOf(attempt.getIntentId());
	}

	/**
	 * Asks for a verify call of an attempt that is not final, at most once per
	 * {@code checkout.verify-interval} per attempt; a request meanwhile is merged into that one.
	 */
	void askForVerification(AttemptProgressView progress, String cause) {
		if (progress.attempt().status().isFinal() || !this.limiter.mayVerify(progress.attempt().id().toString())) {
			return;
		}
		this.transactions.executeWithoutResult(status -> this.attempts.findById(progress.attempt().id())
			.ifPresent(attempt -> this.payments.requestVerification(attempt, cause)));
	}

	// --- Starting an attempt ---

	/**
	 * Starts an attempt on the invoice for the caller, or answers with the attempt the caller's
	 * Idempotency-Key started. Outside any transaction.
	 * @param guard run under the invoice's lock before a new attempt is decided, for the caller's own
	 * checks (a payment link that must still be active)
	 */
	AttemptProgressView start(Caller caller, UUID invoiceId, String idempotencyKey, PaymentAttemptRequest request,
			Viewer viewer, Runnable guard) {
		PaymentService.requireNoTransaction();
		MarketScope.require();
		Set<UUID> verified = new HashSet<>();
		for (int round = 0;; round++) {
			Decision decision = inTransaction(
					() -> decide(caller, invoiceId, idempotencyKey, request, viewer, guard, verified));
			switch (decision) {
				case Decision.Replay replay -> {
					return progress(replay.attemptId(), viewer);
				}
				case Decision.Dispatch dispatch -> {
					try {
						this.payments.callGateway(dispatch.dispatch(), dispatch.phoneNumber(),
								() -> requestHandled(dispatch.keyId()));
					}
					catch (PaymentGatewayUnavailableException unknown) {
						// Not kept as an answer: the same key asks the gateway again.
						this.transactions.executeWithoutResult(status -> requestHandled(dispatch.keyId()));
						throw unknown;
					}
					return progress(dispatch.dispatch().attemptId(), viewer);
				}
				case Decision.VerifyFirst verifyFirst -> {
					if (round >= MAX_VERIFY_ROUNDS) {
						throw new PaymentGatewayUnavailableException(
								"Earlier attempts of invoice " + invoiceId + " kept changing during the fresh verify",
								new IllegalStateException("too many verify rounds"));
					}
					for (UUID earlier : verifyFirst.attemptIds()) {
						freshVerify(earlier);
						verified.add(earlier);
					}
				}
			}
		}
	}

	/**
	 * The fresh verify of an earlier attempt that an acknowledged start makes, synchronously and
	 * outside the per-attempt interval. No answer means the earlier request might still be paid, so
	 * the start is refused (503).
	 */
	private void freshVerify(UUID attemptId) {
		try {
			this.payments.verify(attemptId);
		}
		catch (RuntimeException noAnswer) {
			throw new PaymentGatewayUnavailableException(
					"No answer to the fresh verify of earlier payment attempt " + attemptId, noAnswer);
		}
	}

	private Decision decide(Caller caller, UUID invoiceId, String idempotencyKey, PaymentAttemptRequest request,
			Viewer viewer, Runnable guard, Set<UUID> verified) {
		lockInvoice(invoiceId);
		Instant now = this.payments.now();
		Optional<PaymentIdempotencyKeyEntity> known = this.keys
			.findByCallerAndOperationAndIdempotencyKey(caller.key(), START_OPERATION, idempotencyKey);
		if (known.isPresent() && !now.isBefore(known.get().getExpiresAt())) {
			// Past its retention: the key may be used again.
			this.keys.delete(known.get());
			this.keys.flush();
			known = Optional.empty();
		}
		if (known.isPresent()) {
			return replay(known.get(), invoiceId, request, now);
		}
		guard.run();
		// The invoice's intents are locked before any of them, or their attempts, is read in this
		// transaction: a lock query does not refresh an instance already in the persistence context,
		// so a snapshot read first would be checked as it was before a concurrent change committed.
		lockIntentsOf(invoiceId);
		InvoiceView invoice = this.invoices.get(invoiceId);
		Snapshot snapshot = snapshot(invoice);
		requireNoConflict(snapshot);
		if (snapshot.notFinal().stream().anyMatch(attempt -> attempt.getStatus().moneyMayBeMoving())) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.PAYMENT_IN_PROGRESS,
					"invoice " + invoiceId + " has an attempt being processed");
		}
		// ATTEMPT START ORDER, step 3: the held discounts valid now, a plain read that writes nothing.
		// It is read before the attempt budget, so that budget is judged against the intent step 6
		// will use (a new one when discounts are committed), and the checks answer in billing.yaml's
		// order. Nothing of the discounts is written before the VerifyFirst round below.
		CheckoutDiscountSource.HeldDiscounts held = heldDiscounts(invoice);
		Money amountToPay = amountToPay(invoice, held);
		if (!request.expectedAmount().equals(amountToPay)) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED,
					"invoice " + invoiceId + " no longer owes the expected amount");
		}
		if (exhausted(snapshot, viewer, amountToPay)) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.ATTEMPTS_EXHAUSTED,
					"invoice " + invoiceId + " has no attempts left for this caller");
		}
		List<PaymentAttemptEntity> awaiting = snapshot.notFinal()
			.stream()
			.filter(attempt -> attempt.getStatus().awaitsCustomer())
			.toList();
		if (!awaiting.isEmpty()) {
			if (!request.acknowledgeEarlierAttemptAwaiting()) {
				throw new EarlierPaymentAwaitingException(awaiting.stream()
					.map(attempt -> new EarlierPaymentAwaitingException.EarlierAttempt(attempt.getMethod(),
							channelOf(attempt)))
					.toList());
			}
			List<UUID> unverified = awaiting.stream()
				.map(PaymentAttemptEntity::id)
				.filter(id -> !verified.contains(id))
				.toList();
			if (!unverified.isEmpty()) {
				return new Decision.VerifyFirst(unverified);
			}
		}
		String marketCode = this.payments.marketCode();
		String marketCurrency = marketCurrency(marketCode);
		// Step 4: the method and gateway for the amount after the held discounts.
		PaymentProperties.Method settings = this.properties.method(marketCode, request.method())
			.filter(method -> takes(method, marketCurrency, amountToPay))
			.orElseThrow(() -> new PaymentInvalidInputException("/method", PaymentInvalidInputException.METHOD_NOT_AVAILABLE));
		PaymentGateway gateway = this.router.route(marketCode, request.method())
			.orElseThrow(() -> new PaymentInvalidInputException("/method", PaymentInvalidInputException.METHOD_NOT_AVAILABLE));
		Prompt prompt = prompt(settings, request, caller, now);
		PaymentIntentEntity intent;
		if (held.isEmpty()) {
			intent = (snapshot.usable() != null) ? lockedFreshIntent(snapshot.usable().id())
					: raiseIntent(snapshot, invoice, caller);
		}
		else {
			// Step 5: the held discounts become credit notes. Step 6: the invoice is read again, and
			// the snapshot and InvoiceView read before step 5 are not used past this point.
			commitDiscounts(invoice, held, caller);
			InvoiceView credited = this.invoices.get(invoiceId);
			PaymentIntentEntity open = openIntentPaying(credited);
			intent = (open != null) ? open : raiseIntent(snapshot, credited, caller);
			if (!intent.getAmount().equals(amountToPay)) {
				// Never expected: step 5 refuses a start whose invoice or holds changed since step 3.
				throw new IllegalStateException("invoice " + invoiceId + " would be paid " + intent.getAmount()
						+ " after its discounts, not the " + amountToPay + " the checkout showed");
			}
		}
		this.payments.requireOpen(intent);
		PaymentAttemptEntity attempt = this.payments.recordNewAttempt(intent, request.method(), gateway, settings,
				UuidV7.next().toString(), caller.linkId(), (prompt != null) ? prompt.masked() : null,
				(prompt != null) ? prompt.pseudonym() : null, caller.actor(), caller.source());
		Fingerprint fingerprint = fingerprint(this.secrets.currentKeyId(), invoiceId, request);
		PaymentIdempotencyKeyEntity key;
		try {
			key = this.keys.saveAndFlush(new PaymentIdempotencyKeyEntity(caller.key(), START_OPERATION, idempotencyKey,
					fingerprint.keyId(), fingerprint.value(), attempt.id(), null,
					now.plus(this.properties.checkout().requestLease()),
					now.plus(this.properties.checkout().idempotencyKeyRetention())));
		}
		catch (DataIntegrityViolationException concurrent) {
			// The same key for another invoice, at the same moment: the first one wins.
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.REQUEST_IN_PROGRESS,
					"the Idempotency-Key was taken by a concurrent request");
		}
		return new Decision.Dispatch(this.payments.dispatch(attempt, intent), key.id(),
				(prompt != null) ? prompt.phoneNumber() : null);
	}

	/**
	 * A known Idempotency-Key: its original attempt as it is now, or, for an attempt the gateway never
	 * acknowledged while its intent can still be paid, the gateway asked again with the same gateway
	 * idempotency key.
	 */
	private Decision replay(PaymentIdempotencyKeyEntity key, UUID invoiceId, PaymentAttemptRequest request,
			Instant now) {
		if (key.getHandlingUntil() != null && now.isBefore(key.getHandlingUntil())) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.REQUEST_IN_PROGRESS,
					"the first request with this Idempotency-Key is still being handled");
		}
		if (!matches(key, invoiceId, request)) {
			throw new PaymentIdempotencyKeyReusedException();
		}
		UUID attemptId = Objects.requireNonNull(key.getAttemptId());
		UUID intentId = this.attempts.findIntentIdById(attemptId).orElseThrow();
		PaymentIntentEntity intent = this.payments.lockedIntent(intentId);
		PaymentAttemptEntity attempt = this.payments.lockedAttempt(attemptId);
		if (attempt.getStatus() == PaymentAttemptStatus.CREATED && stillPayable(intent)) {
			key.handleUntil(now.plus(this.properties.checkout().requestLease()));
			return new Decision.Dispatch(this.payments.dispatch(attempt, intent), key.id(), phoneNumberOf(request));
		}
		return new Decision.Replay(attemptId);
	}

	/** The number of a replayed request, as it was valid the first time; null if it no longer parses. */
	private @Nullable String phoneNumberOf(PaymentAttemptRequest request) {
		if (request.phoneNumber() == null) {
			return null;
		}
		try {
			return this.phoneNumbers.parse(request.phoneNumber()).e164();
		}
		catch (InvalidPhoneNumberException invalid) {
			return null;
		}
	}

	private boolean stillPayable(PaymentIntentEntity intent) {
		try {
			this.payments.requireOpen(intent);
			this.payments.requireStillOwed(intent);
			return true;
		}
		catch (PaymentRefusedException refused) {
			return false;
		}
	}

	/** The state-conflict checks of a start, in the contract's order. */
	private static void requireNoConflict(Snapshot snapshot) {
		InvoiceView invoice = snapshot.invoice();
		String why = null;
		if (invoice.status() == InvoiceStatus.PAID || snapshot.paymentBeingAllocated()) {
			why = "is paid, or a confirmed payment is being allocated to it";
		}
		else if (snapshot.combinedOpen()) {
			why = "is held by a combined payment";
		}
		else if (!owes(invoice)) {
			why = "owes nothing or is closed (" + invoice.status() + ")";
		}
		if (why != null) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.STATE_CONFLICT,
					"invoice " + invoice.id() + " " + why);
		}
	}

	/**
	 * The phone number to prompt: required for a method that needs one, refused for any other, valid
	 * for the market, within the link's distinct numbers and the number's prompts per hour.
	 */
	private @Nullable Prompt prompt(PaymentProperties.Method settings, PaymentAttemptRequest request, Caller caller,
			Instant now) {
		if (!settings.requiresPhoneNumber()) {
			if (request.phoneNumber() != null) {
				throw new PaymentInvalidInputException("/phoneNumber", PaymentInvalidInputException.PHONE_NUMBER_INVALID);
			}
			return null;
		}
		if (request.phoneNumber() == null) {
			throw new PaymentInvalidInputException("/phoneNumber", PaymentInvalidInputException.PHONE_NUMBER_REQUIRED);
		}
		PhoneNumberView number;
		try {
			number = this.phoneNumbers.parse(request.phoneNumber());
		}
		catch (InvalidPhoneNumberException invalid) {
			throw new PaymentInvalidInputException("/phoneNumber", PaymentInvalidInputException.PHONE_NUMBER_INVALID);
		}
		if (!number.inMarket()) {
			throw new PaymentInvalidInputException("/phoneNumber", PaymentInvalidInputException.PHONE_NUMBER_INVALID);
		}
		byte[] pseudonym = this.secrets.hmac(PaymentSecrets.Purpose.PHONE_NUMBER, number.e164());
		if (caller.linkId() != null) {
			List<byte[]> prompted = this.attempts.findPhoneNumberPseudonymsByPaymentLinkId(caller.linkId());
			boolean known = prompted.stream().anyMatch(other -> MessageDigest.isEqual(other, pseudonym));
			if (!known && prompted.size() >= this.properties.links().distinctPhoneNumbersPerLink()) {
				throw new PaymentInvalidInputException("/phoneNumber",
						PaymentInvalidInputException.PHONE_NUMBER_LIMIT_REACHED);
			}
		}
		List<Instant> starts = this.attempts.findStartsByPhoneNumberPseudonymSince(pseudonym, now.minus(PROMPT_WINDOW));
		if (starts.size() >= this.properties.checkout().promptsPerPhoneNumberPerHour()) {
			throw new PaymentRequestsThrottledException("prompts per phone number",
					Duration.between(now, starts.getFirst().plus(PROMPT_WINDOW)));
		}
		return new Prompt(number.e164(), mask(number.e164()), pseudonym);
	}

	/** The number with every digit but the last two masked, for example {@code +**********01}. */
	static String mask(String e164) {
		StringBuilder masked = new StringBuilder(e164.length());
		int digits = (int) e164.chars().filter(Character::isDigit).count();
		int seen = 0;
		for (char c : e164.toCharArray()) {
			if (Character.isDigit(c)) {
				seen++;
				masked.append((seen > digits - 2) ? c : '*');
			}
			else {
				masked.append(c);
			}
		}
		return masked.toString();
	}

	/** The checkout's discount source, or none. */
	private CheckoutDiscountSource discountSource() {
		return this.discountSources.getIfAvailable(() -> CheckoutDiscountSource.NONE);
	}

	/** The invoice's held discounts valid now (none for an invoice that owes nothing). */
	private CheckoutDiscountSource.HeldDiscounts heldDiscounts(InvoiceView invoice) {
		if (!owes(invoice)) {
			return CheckoutDiscountSource.HeldDiscounts.none(invoice.currency());
		}
		return discountSource().heldDiscounts(invoice);
	}

	/** What the checkout asks for: the balance less the held discounts. */
	private static Money amountToPay(InvoiceView invoice, CheckoutDiscountSource.HeldDiscounts held) {
		return invoice.balance().minus(held.total());
	}

	/**
	 * ATTEMPT START ORDER, step 5: commits the held discounts the checkout counted, each issuing its
	 * credit note against the invoice. The invoice row is locked and read afresh before the first
	 * credit note (LOCK ORDER step 6, after the discount source's steps 3 to 5); if it no longer owes
	 * what step 3 saw, or the source finds the holds changed, the start is refused with
	 * {@code payment-amount-changed} and the whole transaction rolls back.
	 */
	private void commitDiscounts(InvoiceView invoice, CheckoutDiscountSource.HeldDiscounts held, Caller caller) {
		boolean[] fresh = { false };
		CheckoutDiscountSource.CreditNoteIssuer issuer = (reason, amount) -> {
			if (!fresh[0]) {
				// Locked and read again in one step: the invoice was read at step 3 and is in the
				// persistence context, where a lock query would throw on a version changed since.
				InvoiceEntity locked = this.entityManager.find(InvoiceEntity.class, invoice.id());
				this.entityManager.refresh(locked, LockModeType.PESSIMISTIC_WRITE);
				fresh[0] = true;
				if (!locked.balance().equals(invoice.balance()) || locked.getStatus() != invoice.status()) {
					throw new CheckoutDiscountSource.HeldDiscountsChangedException(
							"invoice " + invoice.id() + " changed since its discounts were counted");
				}
			}
			return this.invoices.issueCreditNote(invoice.id(), reason, amount, CHECKOUT, caller.source());
		};
		try {
			discountSource().commitHeld(invoice, held, issuer);
		}
		catch (CheckoutDiscountSource.HeldDiscountsChangedException changed) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED,
					"the discounts of invoice " + invoice.id() + " changed: " + changed.getMessage());
		}
	}

	/**
	 * ATTEMPT START ORDER, step 6: the invoice's open single-invoice intent, locked and read afresh,
	 * if it is unexpired and pays exactly what the invoice owes now; otherwise null.
	 */
	private @Nullable PaymentIntentEntity openIntentPaying(InvoiceView invoice) {
		Optional<UUID> open = this.intentInvoices.findOpenIntentIdByInvoiceId(invoice.id());
		if (open.isEmpty()) {
			return null;
		}
		PaymentIntentEntity intent = lockedFreshIntent(open.get());
		boolean pays = intent.getStatus() == PaymentIntentStatus.OPEN && this.payments.now().isBefore(intent.getExpiresAt())
				&& this.intentInvoices.countByIntentId(intent.id()) == 1 && intent.getAmount().equals(invoice.balance());
		return pays ? intent : null;
	}

	/**
	 * A new single-invoice intent for what the invoice owes now. An open intent that no longer matches
	 * it (the invoice was credited or partly paid since) is cancelled first; one past its expiry is
	 * expired by {@link PaymentService#createIntent}.
	 */
	private PaymentIntentEntity raiseIntent(Snapshot snapshot, InvoiceView invoice, Caller caller) {
		Optional<UUID> open = this.intentInvoices.findOpenIntentIdByInvoiceId(invoice.id());
		if (open.isPresent()) {
			PaymentIntentEntity stale = lockedFreshIntent(open.get());
			if (stale.getStatus() == PaymentIntentStatus.OPEN && this.payments.now().isBefore(stale.getExpiresAt())
					&& this.intentInvoices.countByIntentId(stale.id()) == 1) {
				this.payments.applyIntent(stale, PaymentIntentEvent.CANCEL, CHECKOUT,
						"its invoice no longer owes what it pays");
				this.intentInvoices.flush();
			}
		}
		PaymentIntentView raised = this.payments.createIntent(List.of(invoice.id()), caller.actor(), caller.source());
		return this.payments.lockedIntent(raised.id());
	}

	/**
	 * Locks every intent of the invoice, in ID order, reading only their IDs first. Intents that pay
	 * the invoice change status only under their own lock (a gateway answer, an expiry, an
	 * allocation), and attempts are added only by the checkout under the invoice's lock, so what the
	 * snapshot then reads stays as it is until this transaction ends.
	 */
	private void lockIntentsOf(UUID invoiceId) {
		for (UUID intentId : this.intentInvoices.findIntentIdsByInvoiceId(invoiceId)) {
			this.payments.lockedIntent(intentId);
		}
	}

	/**
	 * The intent, locked and read again after the lock: an intent raised by another module between
	 * {@link #lockIntentsOf} and the snapshot is in the persistence context unlocked, and the lock
	 * query alone would return that copy as it was.
	 */
	private PaymentIntentEntity lockedFreshIntent(UUID intentId) {
		PaymentIntentEntity intent = this.payments.lockedIntent(intentId);
		this.entityManager.refresh(intent);
		return intent;
	}

	/** Serialises the starts for one invoice until the transaction ends. */
	private void lockInvoice(UUID invoiceId) {
		this.jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", "billing.checkout:" + invoiceId)
			.query((row, number) -> 1)
			.list();
	}

	private void requestHandled(UUID keyId) {
		this.keys.findById(keyId).ifPresent(PaymentIdempotencyKeyEntity::handled);
	}

	// --- Idempotency fingerprints ---

	private Fingerprint fingerprint(String keyId, UUID invoiceId, PaymentAttemptRequest request) {
		return new Fingerprint(keyId, this.secrets.hmac(keyId, PaymentSecrets.Purpose.IDEMPOTENCY_FINGERPRINT,
				fingerprinted(invoiceId, request))
			.orElseThrow());
	}

	private boolean matches(PaymentIdempotencyKeyEntity key, UUID invoiceId, PaymentAttemptRequest request) {
		return this.secrets
			.hmac(key.getFingerprintKeyId(), PaymentSecrets.Purpose.IDEMPOTENCY_FINGERPRINT,
					fingerprinted(invoiceId, request))
			.map(value -> MessageDigest.isEqual(value, key.getFingerprint()))
			.orElse(false);
	}

	/**
	 * What the fingerprint covers: the operation, the invoice and the body, except the acknowledgement,
	 * which a client adds when it resends the same request after the warning.
	 */
	private static String fingerprinted(UUID invoiceId, PaymentAttemptRequest request) {
		return String.join("\n", START_OPERATION, invoiceId.toString(), request.method(),
				request.expectedAmount().amount().stripTrailingZeros().toPlainString(),
				request.expectedAmount().currency(), Objects.requireNonNullElse(request.phoneNumber(), "").strip());
	}

	// --- The checkout's state ---

	/** What the checkout of an invoice is made of, read in the caller's transaction. */
	private Snapshot snapshot(InvoiceView invoice) {
		Instant now = this.payments.now();
		List<IntentOfInvoice> ofInvoice = new ArrayList<>();
		for (PaymentIntentInvoiceEntity share : this.intentInvoices.findByInvoiceId(invoice.id())) {
			PaymentIntentEntity intent = this.intents.findById(share.getIntentId()).orElseThrow();
			ofInvoice.add(new IntentOfInvoice(intent, this.intentInvoices.countByIntentId(intent.id()) == 1));
		}
		ofInvoice.sort(Comparator
			.comparing((IntentOfInvoice of) -> Objects.requireNonNull(of.intent().getCreatedAt()))
			.thenComparing(of -> of.intent().id())
			.reversed());
		List<PaymentIntentEntity> single = ofInvoice.stream()
			.filter(IntentOfInvoice::single)
			.map(IntentOfInvoice::intent)
			.toList();
		boolean combinedOpen = ofInvoice.stream()
			.anyMatch(of -> !of.single() && of.intent().getStatus() == PaymentIntentStatus.OPEN
					&& now.isBefore(of.intent().getExpiresAt()));
		boolean beingAllocated = ofInvoice.stream().anyMatch(of -> of.intent().getStatus() == PaymentIntentStatus.PAID);
		boolean underReview = owes(invoice) && ofInvoice.stream()
			.anyMatch(of -> of.intent().getStatus() == PaymentIntentStatus.ALLOCATION_REFUSED);
		PaymentIntentEntity current = single.stream()
			.filter(intent -> intent.getStatus() == PaymentIntentStatus.OPEN)
			.findFirst()
			.orElse(single.isEmpty() ? null : single.getFirst());
		PaymentIntentEntity usable = (current != null && current.getStatus() == PaymentIntentStatus.OPEN
				&& now.isBefore(current.getExpiresAt()) && current.getAmount().equals(invoice.balance())) ? current
						: null;
		List<PaymentAttemptEntity> shown = new ArrayList<>();
		List<PaymentAttemptEntity> notFinal = new ArrayList<>();
		for (PaymentIntentEntity intent : single) {
			boolean unpaid = !intent.getStatus().isPaid();
			for (PaymentAttemptEntity attempt : this.attempts.findByIntentIdOrderByCreatedAtAscIdAsc(intent.id())) {
				boolean pending = !attempt.getStatus().isFinal();
				if (pending && unpaid) {
					notFinal.add(attempt);
				}
				if ((current != null && intent.id().equals(current.id())) || pending) {
					shown.add(attempt);
				}
			}
		}
		Comparator<PaymentAttemptEntity> newestFirst = Comparator
			.comparing((PaymentAttemptEntity attempt) -> Objects.requireNonNull(attempt.getCreatedAt()))
			.thenComparing(PaymentAttemptEntity::id)
			.reversed();
		shown.sort(newestFirst);
		notFinal.sort(newestFirst);
		Map<UUID, PaymentIntentEntity> byId = new HashMap<>();
		single.forEach(intent -> byId.put(intent.id(), intent));
		return new Snapshot(invoice, byId, current, usable, combinedOpen, beingAllocated, underReview, shown, notFinal);
	}

	/** The checkout's state for the viewer (file header, "CHECKOUT STATE", rules in order). */
	private Situation situation(Snapshot snapshot, Viewer viewer, Money amountToPay) {
		InvoiceView invoice = snapshot.invoice();
		List<PaymentMethodView> methods = owes(invoice)
				? methodsOf(this.payments.marketCode(), marketCurrency(this.payments.marketCode()), amountToPay)
				: List.of();
		if (invoice.status() == InvoiceStatus.PAID || snapshot.paymentBeingAllocated()) {
			return new Situation(CheckoutState.PAID, null, false, methods);
		}
		if (snapshot.combinedOpen()) {
			return new Situation(CheckoutState.NOT_PAYABLE, NotPayableReason.IN_COMBINED_PAYMENT, false, methods);
		}
		if (!snapshot.notFinal().isEmpty()) {
			return new Situation(CheckoutState.IN_PROGRESS, null, owes(invoice), methods);
		}
		if (invoice.status() == InvoiceStatus.VOID || invoice.status() == InvoiceStatus.WRITTEN_OFF) {
			return new Situation(CheckoutState.NOT_PAYABLE, NotPayableReason.INVOICE_CLOSED, false, methods);
		}
		if (!owes(invoice)) {
			return new Situation(CheckoutState.NOT_PAYABLE, NotPayableReason.NOTHING_OWED, false, methods);
		}
		if (exhausted(snapshot, viewer, amountToPay)) {
			return new Situation(CheckoutState.NOT_PAYABLE, NotPayableReason.ATTEMPTS_EXHAUSTED, false, methods);
		}
		if (methods.isEmpty()) {
			return new Situation(CheckoutState.NOT_PAYABLE, NotPayableReason.NO_METHOD_AVAILABLE, false, methods);
		}
		return new Situation(CheckoutState.PAYABLE, null, true, methods);
	}

	/**
	 * Whether the caller has no attempt left: the intent a start would use for {@code amountToPay}
	 * has had all its attempts, or, for a payment link, the link has used its own caps (file header,
	 * "ATTEMPT BUDGETS"). Without held discounts that intent is the snapshot's usable one; with them
	 * it is an open intent at the discounted amount, usually none, since the start then raises a new
	 * intent (promotions.yaml, ATTEMPT START ORDER step 6).
	 */
	private boolean exhausted(Snapshot snapshot, Viewer viewer, Money amountToPay) {
		PaymentIntentEntity usable = usableFor(snapshot, amountToPay);
		if (usable != null && this.attempts.countByIntentId(usable.id()) >= this.properties.maxAttemptsPerIntent()) {
			return true;
		}
		if (viewer.linkId() == null) {
			return false;
		}
		return this.attempts.countByPaymentLinkId(viewer.linkId()) >= this.properties.links().attemptsPerLink()
				|| usable != null && this.attempts.countByIntentIdAndPaymentLinkIdIsNotNull(usable.id()) >= this.properties
					.links()
					.attemptsPerIntent();
	}

	/** The snapshot's current intent if it is open, unexpired and for exactly {@code amount}. */
	private @Nullable PaymentIntentEntity usableFor(Snapshot snapshot, Money amount) {
		PaymentIntentEntity current = snapshot.current();
		return (current != null && current.getStatus() == PaymentIntentStatus.OPEN
				&& this.payments.now().isBefore(current.getExpiresAt()) && current.getAmount().equals(amount)) ? current
						: null;
	}

	private static boolean owes(InvoiceView invoice) {
		return invoice.status().acceptsPayment() && invoice.balance().isPositive();
	}

	private String marketCurrency(String marketCode) {
		return this.markets.getActiveMarket(marketCode).defaultCurrency().code();
	}

	private Optional<UUID> singleInvoiceOf(UUID intentId) {
		List<PaymentIntentInvoiceEntity> shares = this.intentInvoices.findByIntentIdOrderByInvoiceId(intentId);
		return (shares.size() == 1) ? Optional.of(shares.getFirst().getInvoiceId()) : Optional.empty();
	}

	private CheckoutAttemptView attemptView(PaymentAttemptEntity attempt, @Nullable PaymentIntentEntity intent,
			Viewer viewer) {
		PaymentIntentEntity of = (intent != null) ? intent : this.intents.findById(attempt.getIntentId()).orElseThrow();
		boolean sees = viewer.sees(attempt);
		PaymentFailureReason failureReason = (attempt.getStatus() == PaymentAttemptStatus.FAILED)
				? this.router.gateway(attempt.getGateway())
					.map(gateway -> gateway.failureReason(attempt.getFailureCode()))
					.orElse(PaymentFailureReason.OTHER)
				: null;
		URI checkoutUrl = (sees && attempt.getCheckoutUrl() != null
				&& attempt.getStatus() == PaymentAttemptStatus.PENDING) ? URI.create(attempt.getCheckoutUrl()) : null;
		return new CheckoutAttemptView(attempt.id(), attempt.getStatus(), attempt.getMethod(),
				attempt.getCustomerAction(), of.getAmount(), checkoutUrl, sees ? attempt.getPhoneNumberMasked() : null,
				attempt.getCustomerActionExpiresAt(), failureReason, Objects.requireNonNull(attempt.getCreatedAt()),
				attempt.getConfirmedAt(), channelOf(attempt));
	}

	private static PaymentAttemptChannel channelOf(PaymentAttemptEntity attempt) {
		return (attempt.getPaymentLinkId() != null) ? PaymentAttemptChannel.PAYMENT_LINK : PaymentAttemptChannel.SIGNED_IN;
	}

	private <T> T inTransaction(Supplier<T> work) {
		return Objects.requireNonNull(this.transactions.execute(status -> work.get()));
	}

	private <T> T inReadOnlyTransaction(Supplier<T> work) {
		return Objects.requireNonNull(this.readOnly.execute(status -> work.get()));
	}

	// --- Records ---

	/**
	 * Who reads a checkout: the signed-in payer, or a payment link. The checkout URL and the masked
	 * number of an attempt are shown only to the channel that started it, and never in a status-only
	 * read.
	 */
	record Viewer(PaymentAttemptChannel channel, @Nullable UUID linkId, boolean statusOnly) {

		static final Viewer SIGNED_IN = new Viewer(PaymentAttemptChannel.SIGNED_IN, null, false);

		static Viewer link(UUID linkId) {
			return new Viewer(PaymentAttemptChannel.PAYMENT_LINK, linkId, false);
		}

		static Viewer linkStatusOnly(UUID linkId) {
			return new Viewer(PaymentAttemptChannel.PAYMENT_LINK, linkId, true);
		}

		boolean sees(PaymentAttemptEntity attempt) {
			if (this.statusOnly) {
				return false;
			}
			return (this.channel == PaymentAttemptChannel.SIGNED_IN) ? attempt.getPaymentLinkId() == null
					: Objects.equals(this.linkId, attempt.getPaymentLinkId());
		}

	}

	/**
	 * Who starts an attempt: the Idempotency-Key's scope, the actor and source recorded, and the link
	 * it goes through, if any.
	 */
	record Caller(String key, Actor actor, String source, @Nullable UUID linkId) {

	}

	private sealed interface Decision {

		/** Answer with the attempt the key started, as it is now. */
		record Replay(UUID attemptId) implements Decision {

		}

		/** Ask the gateway to start the committed attempt. */
		record Dispatch(PaymentService.Dispatch dispatch, UUID keyId, @Nullable String phoneNumber) implements Decision {

			@Override
			public String toString() {
				return "Dispatch[attempt=" + this.dispatch.attemptId() + "]";
			}

		}

		/** Verify these earlier attempts afresh, then decide again. */
		record VerifyFirst(List<UUID> attemptIds) implements Decision {

		}

	}

	private record Prompt(String phoneNumber, String masked, byte[] pseudonym) {

		@Override
		public String toString() {
			return "Prompt[(hidden)]";
		}

	}

	private record Fingerprint(String keyId, byte[] value) {

	}

	private record IntentOfInvoice(PaymentIntentEntity intent, boolean single) {

	}

	private record Snapshot(InvoiceView invoice, Map<UUID, PaymentIntentEntity> intentsById,
			@Nullable PaymentIntentEntity current, @Nullable PaymentIntentEntity usable, boolean combinedOpen,
			boolean paymentBeingAllocated, boolean underReview, List<PaymentAttemptEntity> shown,
			List<PaymentAttemptEntity> notFinal) {

	}

	private record Situation(CheckoutState state, @Nullable NotPayableReason notPayableReason, boolean payNow,
			List<PaymentMethodView> methods) {

	}

}
