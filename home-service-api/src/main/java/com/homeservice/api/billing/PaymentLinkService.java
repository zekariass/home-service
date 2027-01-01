package com.homeservice.api.billing;

import java.net.URI;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.PaymentRateLimiter;
import com.homeservice.api.billing.payment.PaymentSecrets;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptEntity;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIdempotencyKeyEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIdempotencyKeyRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentInvoiceRepository;
import com.homeservice.api.billing.payment.persistence.PaymentLinkEntity;
import com.homeservice.api.billing.payment.persistence.PaymentLinkRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Payment links (Design §6.2 assisted journeys, §6.3 reminders, §10.5; contract {@code billing.yaml},
 * "PAYMENT-LINK TOKEN"): a signed, expiring credential for the checkout of ONE invoice, sent by SMS
 * or WhatsApp, which opens the website's checkout without signing in.
 * <p>
 * <b>The token</b> is 256 random bits from {@link SecureRandom}, base64url (43 characters). Only its
 * HMAC-SHA256 under a server key ({@link PaymentSecrets.Purpose#PAYMENT_LINK_TOKEN}) is stored, with
 * the key's ID so keys can be rotated; no reversible copy is kept anywhere, so a database copy cannot
 * be used as a link, and the URL is in the creating answer only. A token is looked up by that HMAC
 * (under the current key, then the previous one) and the stored hash compared in constant time. The
 * invoice, market, expiry and revocation are on the record, so a token cannot name another invoice,
 * and expiry and revocation are checked on every request. The token is never logged, put in an event,
 * an audit detail, a timeline entry, an idempotency record or an error message.
 * <p>
 * <b>A link pays exactly one invoice</b>: every link operation acts on the link's own invoice, and an
 * attempt of another invoice is answered as unknown. Once the link has expired or was revoked, every
 * operation answers {@link PaymentLinkExpiredException}, except a status-only read and the return of
 * an attempt started through it, for {@code links.attempt-readable-after-end}.
 * <p>
 * <b>Market scope.</b> {@link #resolve} needs none: the token names the market. Every other method
 * works in the caller's {@link MarketScope}, which for a link request is the market {@link #resolve}
 * returned, entered by the caller before any transaction.
 */
@Service
public class PaymentLinkService {

	/** Timer action: a link's expiry. */
	/** The source recorded for starts through a link. */
	static final String LINK_SOURCE = "payment-link";

	static final String EXPIRE_ACTION = "billing.payment-link.expire";

	/** The operation a link creation's Idempotency-Key is scoped to. */
	static final String CREATE_OPERATION = "create-payment-link";

	/** The token's shape (contract {@code PaymentLinkToken}). */
	public static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43,128}");

	private static final int TOKEN_BYTES = 32;

	private static final Actor LINKS = Actor.system("billing-payment-links");

	/** The actor of attempts started through a link: the link's holder is no signed-in user. */
	static final Actor LINK_HOLDER = Actor.system("billing-payment-link");

	private static final SecureRandom RANDOM = new SecureRandom();

	private final PaymentLinkRepository links;

	private final PaymentIdempotencyKeyRepository keys;

	private final PaymentAttemptRepository attempts;

	private final PaymentIntentInvoiceRepository intentInvoices;

	private final InvoiceService invoices;

	private final CheckoutService checkout;

	private final PaymentService payments;

	private final PaymentSecrets secrets;

	private final PaymentProperties properties;

	private final PaymentRateLimiter limiter;

	private final StatusHistory history;

	private final AuditLog audit;

	private final Timers timers;

	private final TransactionTemplate readOnly;

	PaymentLinkService(PaymentLinkRepository links, PaymentIdempotencyKeyRepository keys,
			PaymentAttemptRepository attempts, PaymentIntentInvoiceRepository intentInvoices, InvoiceService invoices,
			CheckoutService checkout, PaymentService payments, PaymentSecrets secrets, PaymentProperties properties,
			PaymentRateLimiter limiter, StatusHistory history, AuditLog audit, Timers timers,
			PlatformTransactionManager transactionManager) {
		this.links = links;
		this.keys = keys;
		this.attempts = attempts;
		this.intentInvoices = intentInvoices;
		this.invoices = invoices;
		this.checkout = checkout;
		this.payments = payments;
		this.secrets = secrets;
		this.properties = properties;
		this.limiter = limiter;
		this.history = history;
		this.audit = audit;
		this.timers = timers;
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	// --- Creating, listing and revoking (staff and the system) ---

	/**
	 * Creates a payment link for the invoice for a staff user, or answers with the link this
	 * Idempotency-Key created, as it is now and WITHOUT its URL (contract
	 * {@code createAdminInvoicePaymentLink}). Recorded in the AuditLog with the link and invoice IDs.
	 * @param staffUserId the staff user, who sends the URL to the payer
	 * @throws InvoiceNotFoundException if the market has no such invoice, or it is a draft
	 * @throws PaymentCheckoutConflictException if the invoice owes nothing, is closed, or a combined
	 * payment holds it
	 * @throws PaymentIdempotencyKeyReusedException if the staff user used the key for another invoice
	 */
	@Transactional
	public CreatedPaymentLink create(UUID invoiceId, UUID staffUserId, String idempotencyKey) {
		UUID marketId = MarketScope.require();
		Instant now = this.payments.now();
		String caller = "staff:" + staffUserId;
		Optional<PaymentIdempotencyKeyEntity> known = this.keys.findByCallerAndOperationAndIdempotencyKey(caller,
				CREATE_OPERATION, idempotencyKey);
		if (known.isPresent() && !now.isBefore(known.get().getExpiresAt())) {
			this.keys.delete(known.get());
			this.keys.flush();
			known = Optional.empty();
		}
		if (known.isPresent()) {
			PaymentIdempotencyKeyEntity key = known.get();
			boolean same = this.secrets
				.hmac(key.getFingerprintKeyId(), PaymentSecrets.Purpose.IDEMPOTENCY_FINGERPRINT,
						CREATE_OPERATION + "\n" + invoiceId)
				.map(value -> MessageDigest.isEqual(value, key.getFingerprint()))
				.orElse(false);
			if (!same) {
				throw new PaymentIdempotencyKeyReusedException();
			}
			return new CreatedPaymentLink(view(link(Objects.requireNonNull(key.getPaymentLinkId()))), null);
		}
		NewLink created = newLink(invoiceId, PaymentLinkOrigin.STAFF, staffUserId, Actor.staff(staffUserId.toString()),
				marketId, now);
		String keyId = this.secrets.currentKeyId();
		try {
			this.keys.saveAndFlush(new PaymentIdempotencyKeyEntity(caller, CREATE_OPERATION, idempotencyKey, keyId,
					this.secrets.hmac(keyId, PaymentSecrets.Purpose.IDEMPOTENCY_FINGERPRINT,
							CREATE_OPERATION + "\n" + invoiceId)
						.orElseThrow(),
					null, created.link().id(), null, now.plus(this.properties.checkout().idempotencyKeyRetention())));
		}
		catch (DataIntegrityViolationException concurrent) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.REQUEST_IN_PROGRESS,
					"the Idempotency-Key was taken by a concurrent request");
		}
		return new CreatedPaymentLink(view(created.link()), created.url());
	}

	/**
	 * Creates a payment link for a payment reminder (Design §6.3: "a direct link to checkout"), for
	 * the communications module at send time: it passes the URL straight to the SMS or WhatsApp
	 * provider and keeps it nowhere. Recorded in the AuditLog with the link and invoice IDs.
	 * @throws InvoiceNotFoundException if the market has no such invoice, or it is a draft
	 * @throws PaymentCheckoutConflictException if the invoice owes nothing, is closed, or a combined
	 * payment holds it
	 */
	@Transactional
	public CreatedPaymentLink createReminderLink(UUID invoiceId) {
		return createReminderLink(invoiceId, null);
	}

	/**
	 * As {@link #createReminderLink(UUID)}, expiring at {@code expiresAt} instead of after the
	 * configured lifetime: a payment reminder's link expires when the invoice's grace period ends
	 * (decided by the owner, 2027-01-01, PR #128 open question 4).
	 */
	@Transactional
	public CreatedPaymentLink createReminderLink(UUID invoiceId, @Nullable Instant expiresAt) {
		UUID marketId = MarketScope.require();
		NewLink created = newLink(invoiceId, PaymentLinkOrigin.PAYMENT_REMINDER, null, LINKS, marketId,
				this.payments.now(), expiresAt);
		return new CreatedPaymentLink(view(created.link()), created.url());
	}

	private NewLink newLink(UUID invoiceId, PaymentLinkOrigin origin, @Nullable UUID staffUserId, Actor actor,
			UUID marketId, Instant now) {
		return newLink(invoiceId, origin, staffUserId, actor, marketId, now, null);
	}

	private NewLink newLink(UUID invoiceId, PaymentLinkOrigin origin, @Nullable UUID staffUserId, Actor actor,
			UUID marketId, Instant now, @Nullable Instant expiresAt) {
		InvoiceView invoice = this.invoices.get(invoiceId);
		if (invoice.status() == InvoiceStatus.DRAFT) {
			throw new InvoiceNotFoundException(invoiceId);
		}
		if (!invoice.status().acceptsPayment() || !invoice.balance().isPositive() || heldByCombinedPayment(invoiceId)) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.STATE_CONFLICT,
					"invoice " + invoiceId + " (" + invoice.status() + ") takes no payment link");
		}
		URI base = this.properties.links().websiteBaseUrl();
		if (base == null) {
			throw new IllegalStateException("home-service.payments.links.website-base-url is not configured");
		}
		String token = newToken();
		String keyId = this.secrets.currentKeyId();
		PaymentLinkEntity link = this.links.save(new PaymentLinkEntity(invoiceId, origin, staffUserId, keyId,
				this.secrets.hmac(keyId, PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, token).orElseThrow(),
				(expiresAt != null) ? expiresAt : now.plus(this.properties.links().lifetime())));
		this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_LINK, link.id(), marketId,
				link.getStatus(), "CREATE", actor, PaymentService.SOURCE, null, now));
		this.timers.schedule(TimerRequest
			.of(TimerTarget.of(PaymentRecords.PAYMENT_LINK, link.id()), EXPIRE_ACTION, link.getExpiresAt())
			.withIdempotencyKey(EXPIRE_ACTION + ":" + link.id()));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("invoiceId", invoiceId.toString());
		details.put("origin", origin.name());
		details.put("expiresAt", link.getExpiresAt().toString());
		this.audit.append(new AuditRecord(actor, "billing.payment-link.created", PaymentRecords.PAYMENT_LINK,
				link.id().toString(), marketId, details));
		String path = base.toString().endsWith("/") ? base + "pay/" + token : base + "/pay/" + token;
		return new NewLink(link, URI.create(path));
	}

	private boolean heldByCombinedPayment(UUID invoiceId) {
		return this.intentInvoices.findOpenIntentIdByInvoiceId(invoiceId)
			.map(intentId -> this.intentInvoices.countByIntentId(intentId) > 1)
			.orElse(false);
	}

	/** 256 random bits, base64url without padding: 43 characters. */
	static String newToken() {
		byte[] bytes = new byte[TOKEN_BYTES];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/**
	 * The invoice's payment links, newest first, never their tokens or URLs.
	 * @throws InvoiceNotFoundException if the market has no such invoice
	 */
	@Transactional(readOnly = true)
	public List<PaymentLinkView> linksOf(UUID invoiceId) {
		MarketScope.require();
		this.invoices.get(invoiceId);
		return this.links.findByInvoiceIdOrderByCreatedAtDescIdDesc(invoiceId).stream().map(this::view).toList();
	}

	/**
	 * Revokes an active link (ACTIVE to REVOKED, with a reason code), recorded in the AuditLog. An
	 * attempt already started through it is unaffected at the gateway.
	 * @param version the link's current version (the contract's {@code lockVersion})
	 * @throws PaymentLinkNotFoundByIdException if the market has no such link
	 * @throws org.springframework.orm.ObjectOptimisticLockingFailureException if the version is not the
	 * current one (409 concurrent-change)
	 * @throws PaymentCheckoutConflictException if the link has expired or was revoked already
	 */
	@Transactional
	public PaymentLinkView revoke(UUID linkId, long version, PaymentLinkRevocationReason reason, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		PaymentLinkEntity link = this.links.lockById(linkId)
			.orElseThrow(() -> new PaymentLinkNotFoundByIdException(linkId));
		if (link.getVersion() != version) {
			throw new org.springframework.orm.ObjectOptimisticLockingFailureException(PaymentLinkEntity.class, linkId);
		}
		Instant now = this.payments.now();
		if (link.getStatus() != PaymentLinkStatus.ACTIVE || !now.isBefore(link.getExpiresAt())) {
			throw new PaymentCheckoutConflictException(PaymentCheckoutConflictException.Kind.STATE_CONFLICT,
					"payment link " + linkId + " is " + link.getStatus());
		}
		Actor staff = Actor.staff(staffUserId.toString());
		TransitionResult<PaymentLinkStatus, PaymentLinkEvent> result = PaymentLinkLifecycle.TABLE
			.apply(link.getStatus(), PaymentLinkEvent.REVOKE, staff, PaymentLinkLifecycle.Context.NONE);
		link.moveTo(result.to());
		link.recordRevocation(now, reason);
		this.history.recordTransition(PaymentRecords.PAYMENT_LINK, link.id(), marketId, result, PaymentService.SOURCE,
				reason.name(), now);
		this.timers.cancel(TimerTarget.of(PaymentRecords.PAYMENT_LINK, link.id()), EXPIRE_ACTION);
		this.audit.append(new AuditRecord(staff, "billing.payment-link.revoked", PaymentRecords.PAYMENT_LINK,
				link.id().toString(), marketId, Map.of("invoiceId", link.getInvoiceId().toString(), "reason", reason.name())));
		this.links.flush();
		return view(link);
	}

	/** The expiry timer fired: an active link past its expiry expires. */
	@Transactional
	void expire(UUID linkId) {
		UUID marketId = MarketScope.require();
		this.links.lockById(linkId).ifPresent(link -> {
			Instant now = this.payments.now();
			if (link.getStatus() == PaymentLinkStatus.ACTIVE && !now.isBefore(link.getExpiresAt())) {
				TransitionResult<PaymentLinkStatus, PaymentLinkEvent> result = PaymentLinkLifecycle.TABLE
					.apply(link.getStatus(), PaymentLinkEvent.EXPIRE, LINKS, PaymentLinkLifecycle.Context.NONE);
				link.moveTo(result.to());
				this.history.recordTransition(PaymentRecords.PAYMENT_LINK, link.id(), marketId, result,
						PaymentService.SOURCE, null, now);
			}
		});
	}

	// --- Using a link (anyone holding its token) ---

	/**
	 * The link a token names, and its market, after the request limits: per client address, per link
	 * (counted by the token's pseudonym, before any lookup) and, for a token no link has, the global
	 * limit on unknown lookups. Needs no market scope and no transaction.
	 * @param token the token from the request body, already checked against {@link #TOKEN}
	 * @param clientAddress the client's address, for the per-IP limit
	 * @throws PaymentRequestsThrottledException (429) if a limit is used up
	 * @throws PaymentLinkNotFoundException (404) if no link has this token
	 */
	public PaymentLinkAccess resolve(String token, String clientAddress) {
		if (!TOKEN.matcher(token).matches()) {
			throw new IllegalArgumentException("Not a payment-link token");
		}
		this.limiter.acquire(PaymentRateLimiter.Limit.CLIENT_IP, clientAddress);
		this.limiter.acquire(PaymentRateLimiter.Limit.PAYMENT_LINK, token);
		for (String keyId : this.secrets.keyIds()) {
			byte[] hash = this.secrets.hmac(keyId, PaymentSecrets.Purpose.PAYMENT_LINK_TOKEN, token).orElseThrow();
			Optional<String> found = this.links.findIdAndMarketByToken(keyId, hash);
			// The index finds the row by the keyed hash, which a client cannot steer; the stored hash is
			// then compared in constant time as well.
			if (found.isPresent()) {
				String[] parts = found.get().split(" ");
				if (MessageDigest.isEqual(HexFormat.of().parseHex(parts[2]), hash)) {
					return new PaymentLinkAccess(UUID.fromString(parts[0]), UUID.fromString(parts[1]));
				}
			}
		}
		this.limiter.acquire(PaymentRateLimiter.Limit.UNKNOWN_PAYMENT_LINKS, "all");
		throw new PaymentLinkNotFoundException();
	}

	/**
	 * The checkout the link opens: its invoice's checkout without personal data, and when the link
	 * expires. Records {@code lastOpenedAt} (best-effort) and changes nothing else.
	 * @throws PaymentLinkExpiredException (410) if the link expired or was revoked
	 */
	@Transactional
	public PaymentLinkCheckoutView checkout(PaymentLinkAccess access) {
		PaymentLinkEntity link = activeLink(access);
		this.links.recordOpened(link.id(), this.payments.now());
		return new PaymentLinkCheckoutView(link.getExpiresAt(),
				this.checkout.checkoutOf(this.invoices.get(link.getInvoiceId()), CheckoutService.Viewer.link(link.id())));
	}

	/**
	 * Starts an attempt on the link's invoice, or answers with the attempt this Idempotency-Key started
	 * through the link, as {@link CheckoutService#startAttempt}, with the link's own limits. The
	 * attempt is recorded with the link as its source. Outside any transaction.
	 * @throws PaymentLinkExpiredException (410) if the link expired or was revoked
	 */
	public AttemptProgressView startAttempt(PaymentLinkAccess access, String idempotencyKey,
			PaymentAttemptRequest request) {
		PaymentService.requireNoTransaction();
		PaymentLinkEntity link = Objects.requireNonNull(this.readOnly.execute(status -> activeLink(access)));
		UUID linkId = link.id();
		// The history's source is the channel; the link itself is on the attempt (payment_link_id).
		CheckoutService.Caller caller = new CheckoutService.Caller("payment-link:" + linkId, LINK_HOLDER,
				LINK_SOURCE, linkId);
		return this.checkout.start(caller, link.getInvoiceId(), idempotencyKey, request,
				CheckoutService.Viewer.link(linkId), () -> lockedActiveLink(access));
	}

	/**
	 * An attempt on the link's invoice, to follow it, as {@link CheckoutService#attempt}. After the
	 * link expired or was revoked, an attempt started through it stays readable, status only, for
	 * {@code links.attempt-readable-after-end}.
	 * @throws PaymentLinkNotFoundException (404) if the attempt is not on the link's invoice
	 * @throws PaymentLinkExpiredException (410) if the link ended and the attempt is not readable
	 */
	public AttemptProgressView attempt(PaymentLinkAccess access, UUID attemptId) {
		AttemptProgressView progress = this.checkout.progress(attemptId, viewerFor(access, attemptId));
		this.checkout.askForVerification(progress, "poll");
		return progress;
	}

	/**
	 * The payer came back from the gateway's hosted page through the link: asks for a verify call and
	 * changes nothing else, as {@link CheckoutService#recordReturn}.
	 * @throws PaymentLinkNotFoundException (404) if the attempt is not on the link's invoice
	 * @throws PaymentLinkExpiredException (410) if the link ended and the attempt is not readable
	 */
	public AttemptProgressView recordReturn(PaymentLinkAccess access, UUID attemptId) {
		AttemptProgressView progress = this.checkout.progress(attemptId, viewerFor(access, attemptId));
		this.checkout.askForVerification(progress, "customer-return");
		return progress;
	}

	/** How the link sees one attempt: in full while it is active, status only for a while after. */
	private CheckoutService.Viewer viewerFor(PaymentLinkAccess access, UUID attemptId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> {
			PaymentLinkEntity link = link(access);
			PaymentAttemptEntity attempt = this.attempts.findById(attemptId).orElseThrow(PaymentLinkNotFoundException::new);
			if (!this.checkout.invoiceOf(attempt).map(link.getInvoiceId()::equals).orElse(false)) {
				throw new PaymentLinkNotFoundException();
			}
			Instant now = this.payments.now();
			if (isActive(link, now)) {
				return CheckoutService.Viewer.link(link.id());
			}
			if (link.id().equals(attempt.getPaymentLinkId())
					&& now.isBefore(endOf(link).plus(this.properties.links().attemptReadableAfterEnd()))) {
				return CheckoutService.Viewer.linkStatusOnly(link.id());
			}
			throw new PaymentLinkExpiredException("payment link " + link.id() + " ended");
		}));
	}

	private PaymentLinkEntity link(PaymentLinkAccess access) {
		if (!MarketScope.require().equals(access.marketId())) {
			throw new IllegalStateException("A payment link is used in its own market");
		}
		return this.links.findById(access.linkId()).orElseThrow(PaymentLinkNotFoundException::new);
	}

	private PaymentLinkEntity activeLink(PaymentLinkAccess access) {
		PaymentLinkEntity link = link(access);
		if (!isActive(link, this.payments.now())) {
			throw new PaymentLinkExpiredException("payment link " + link.id() + " is " + link.getStatus());
		}
		return link;
	}

	/** Under the link's lock, so a start and a revocation of the link do not overlap. */
	private void lockedActiveLink(PaymentLinkAccess access) {
		link(access);
		PaymentLinkEntity link = this.links.lockById(access.linkId()).orElseThrow(PaymentLinkNotFoundException::new);
		if (!isActive(link, this.payments.now())) {
			throw new PaymentLinkExpiredException("payment link " + link.id() + " is " + link.getStatus());
		}
	}

	private static boolean isActive(PaymentLinkEntity link, Instant now) {
		return link.getStatus() == PaymentLinkStatus.ACTIVE && now.isBefore(link.getExpiresAt());
	}

	/** When the link stopped working: its revocation, else its expiry. */
	private static Instant endOf(PaymentLinkEntity link) {
		return (link.getRevokedAt() != null) ? link.getRevokedAt() : link.getExpiresAt();
	}

	private PaymentLinkView view(PaymentLinkEntity link) {
		return new PaymentLinkView(link.id(), link.getInvoiceId(), link.getStatus(), link.getOrigin(),
				link.getCreatedByStaffUserId(), BillingPeriods.micros(Objects.requireNonNull(link.getCreatedAt())),
				link.getExpiresAt(), link.getLastOpenedAt(), link.getRevokedAt(), link.getRevocationReason(),
				link.getVersion());
	}

	private PaymentLinkEntity link(UUID linkId) {
		return this.links.findById(linkId).orElseThrow(() -> new PaymentLinkNotFoundByIdException(linkId));
	}

	private record NewLink(PaymentLinkEntity link, URI url) {

		@Override
		public String toString() {
			return "NewLink[link=" + this.link.id() + "]";
		}

	}

}
