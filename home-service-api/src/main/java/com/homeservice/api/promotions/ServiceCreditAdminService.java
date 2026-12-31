package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * Service credit in Admin (promotions.yaml {@code /api/v1/admin/...service-credit...}): staff grant
 * goodwill credit, a checker who did not request it approves or rejects a grant above
 * {@code goodwillApprovalThreshold} (MAKER-CHECKER, Q18), and staff revoke what remains of an ACTIVE
 * grant. Credit is never cash: for money back there is a refund, for a correction a credit note.
 * <p>
 * <b>Locks.</b> Every change takes the customer's credit account first (LOCK ORDER step 3), reads
 * the grant again under it and compares the {@code lockVersion} the client read (409
 * {@code concurrent-change} otherwise); a revocation then releases the HELD discounts that reserve
 * the grant (step 5) before it locks the grant itself; the status history and the AuditLog
 * ({@code promotions.service-credit.granted}, {@code .grant-approved}, {@code .grant-rejected},
 * {@code .revoked}: the grant's ID, the amount and the reason code, never the note) are written
 * last, in the same transaction (step 7). Works in the caller's market.
 * <p>
 * OPEN-QUESTION (P1.Q0-C, Q18; https://github.com/zekariass/home-service/pull/98): the contract
 * mirrors a pending goodwill grant into identity's approval queue (action
 * {@code promotions.grant-service-credit}); identity has no owner-decided request on main, so the
 * maker-checker rule is enforced here alone, as for promotions, and the mirror is a follow-up.
 * <p>
 * OPEN-QUESTION (P1.Q0-C; https://github.com/zekariass/home-service/pull/98): the contract's
 * {@code unknown_customer} needs a published way to ask identity (or the customer module) whether a
 * customer exists in the market; there is none on main. Placeholder: the customer ID is taken as
 * given, and credit granted to an ID nobody holds can never be spent (only its holder can use it).
 */
@Service
public class ServiceCreditAdminService {

	static final String GRANT_OPERATION = "createAdminServiceCreditGrant";

	static final String TARGET_TYPE = "promotions.service-credit-grant";

	private final ServiceCreditGrantRepository grants;

	private final PromotionCounters counters;

	private final ServiceCreditGrants lifecycle;

	private final DiscountChecks checks;

	private final PromotionRecords records;

	private final PromotionIdempotency idempotency;

	private final EntityManager entityManager;

	ServiceCreditAdminService(ServiceCreditGrantRepository grants, PromotionCounters counters,
			ServiceCreditGrants lifecycle, DiscountChecks checks, PromotionRecords records,
			PromotionIdempotency idempotency, EntityManager entityManager) {
		this.grants = grants;
		this.counters = counters;
		this.lifecycle = lifecycle;
		this.checks = checks;
		this.records = records;
		this.idempotency = idempotency;
		this.entityManager = entityManager;
	}

	/**
	 * Grants the customer GOODWILL credit: ACTIVE at once at or below
	 * {@code goodwillApprovalThreshold}, expiring after {@code goodwillCreditExpiryDays}; above it,
	 * PENDING_APPROVAL until a checker decides. Answers as the first request with this
	 * Idempotency-Key did.
	 * @param request the request's canonical form, which the key's fingerprint covers
	 * @throws PromotionInvalidInputException {@code invalid} at {@code /amount}
	 * @throws PromotionStateConflictException if the market takes no service credit
	 * @throws PromotionIdempotencyKeyReusedException if the key was used with another request
	 */
	@Transactional(noRollbackFor = { PromotionInvalidInputException.class, PromotionRefusalReplayException.class })
	public ServiceCreditGrantView grantGoodwill(UUID customerId, Money amount, GoodwillReason reason,
			@Nullable String note, Actor actor, String idempotencyKey, String request) {
		MarketScope.require();
		UUID staffId = staffId(actor);
		Instant now = this.records.now();
		PromotionIdempotency.Request keyed = new PromotionIdempotency.Request(GRANT_OPERATION, "staff:" + staffId,
				idempotencyKey, request);
		this.idempotency.lock(keyed);
		Optional<PromotionIdempotency.Answer> answer = this.idempotency.find(keyed, now);
		if (answer.isPresent()) {
			PromotionRefusalReplayException refusal = answer.get().refusal();
			if (refusal != null) {
				throw refusal;
			}
			return PromotionViews.grant(find(Objects.requireNonNull(answer.get().resultId())));
		}
		PromotionsProperties.Market market = this.checks.market()
			.orElseThrow(() -> new PromotionStateConflictException("the market takes no service credit"));
		CurrencyDefinition currency = this.records.currency(this.records.market().defaultCurrency().code());
		try {
			// Refused before anything of the grant is written.
			if (!amount.currency().equals(currency.code()) || !amount.isPositive() || !amount.isAlignedTo(currency)) {
				throw new PromotionInvalidInputException("/amount", PromotionInvalidInputException.INVALID);
			}
		}
		catch (PromotionInvalidInputException refusal) {
			this.idempotency.refused(keyed, refusal, now);
			throw refusal;
		}
		boolean needsApproval = amount.isGreaterThan(market.goodwillApprovalThreshold(currency));
		// Step 3: the customer's credit account.
		UUID accountId = this.counters.lockCreditAccount(customerId, currency.code(), now);
		ServiceCreditGrantEntity grant = this.lifecycle.create(new ServiceCreditGrantEntity(accountId, customerId,
				ServiceCreditSource.GOODWILL, amount, currency, market.goodwillCreditExpiryDays(),
				needsApproval ? null : now, reason, staffId, null, null, note), actor, PromotionRecords.STAFF_SOURCE);
		audit(actor, "promotions.service-credit.granted", grant, grant.getAmount(), reason.name());
		this.idempotency.succeeded(keyed, grant.id(), now);
		return PromotionViews.grant(grant);
	}

	/**
	 * The checker's decision on a pending goodwill grant: APPROVE (PENDING_APPROVAL -approve->
	 * ACTIVE, expiring {@code goodwillCreditExpiryDays} after now) or REJECT (-reject-> REJECTED,
	 * with a note).
	 * @throws ServiceCreditGrantNotFoundException if the market has no such grant
	 * @throws PromotionStateConflictException if it is not PENDING_APPROVAL
	 * @throws PromotionMakerCannotApproveException if the checker granted it
	 */
	@Transactional
	public ServiceCreditGrantView decide(UUID grantId, long lockVersion, boolean approve, @Nullable String note,
			Actor actor) {
		if (!approve && note == null) {
			throw new PromotionInvalidInputException("/note", PromotionInvalidInputException.REQUIRED);
		}
		UUID checker = staffId(actor);
		ServiceCreditGrantEntity grant = lockForChange(grantId, lockVersion);
		ServiceCreditGrantLifecycle.Event event = approve ? ServiceCreditGrantLifecycle.Event.APPROVE
				: ServiceCreditGrantLifecycle.Event.REJECT;
		ServiceCreditGrantLifecycle.Context context = new ServiceCreditGrantLifecycle.Context(false, false);
		// The state first (409), then the maker (403); both before anything is written.
		PromotionRecords.apply(ServiceCreditGrantLifecycle.TABLE, grant.getStatus(), event, actor, context);
		if (checker.equals(grant.getGrantedByStaffId())) {
			throw new PromotionMakerCannotApproveException("the grant");
		}
		this.lifecycle.changeStatus(grantId, event, actor, context, null, note);
		audit(actor, approve ? "promotions.service-credit.grant-approved" : "promotions.service-credit.grant-rejected",
				grant, grant.getAmount(), null);
		return PromotionViews.grant(grant);
	}

	/**
	 * Revokes what remains of an ACTIVE grant (ACTIVE -revoke-> REVOKED): the HELD discounts that
	 * reserve it are released first; what was already spent is never taken back.
	 * @throws ServiceCreditGrantNotFoundException if the market has no such grant
	 * @throws PromotionStateConflictException if it is not ACTIVE (pending, rejected, used up,
	 * expired or revoked)
	 */
	@Transactional
	public ServiceCreditGrantView revoke(UUID grantId, long lockVersion, RevocationReason reason, @Nullable String note,
			Actor actor) {
		staffId(actor);
		ServiceCreditGrantEntity grant = lockForChange(grantId, lockVersion);
		this.lifecycle.changeStatus(grantId, ServiceCreditGrantLifecycle.Event.REVOKE, actor,
				new ServiceCreditGrantLifecycle.Context(false, false), reason, note);
		audit(actor, "promotions.service-credit.revoked", grant, Objects.requireNonNull(grant.getEnded(), "ended"),
				reason.name());
		return PromotionViews.grant(grant);
	}

	/**
	 * The grant, after its customer's credit account is locked (step 3), read again under the lock,
	 * at the version the client read.
	 */
	private ServiceCreditGrantEntity lockForChange(UUID grantId, long lockVersion) {
		MarketScope.require();
		ServiceCreditGrantEntity grant = find(grantId);
		this.counters.lockCreditAccount(grant.getCustomerId(), grant.getAmount().currency(), this.records.now());
		this.entityManager.refresh(grant);
		if (grant.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(ServiceCreditGrantEntity.class, grantId);
		}
		return grant;
	}

	private ServiceCreditGrantEntity find(UUID grantId) {
		return this.grants.findById(grantId).orElseThrow(() -> new ServiceCreditGrantNotFoundException(grantId));
	}

	private void audit(Actor actor, String action, ServiceCreditGrantEntity grant, Money amount,
			@Nullable String reason) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("grantId", grant.id().toString());
		details.put("customerId", grant.getCustomerId().toString());
		details.put("status", grant.getStatus().name());
		details.put("amount", amount.amount().toPlainString());
		details.put("currency", amount.currency());
		if (reason != null) {
			details.put("reason", reason);
		}
		this.records.audit(actor, action, TARGET_TYPE, grant.id(), details);
	}

	private static UUID staffId(Actor actor) {
		if (actor.type() != ActorType.STAFF) {
			throw new IllegalArgumentException("Only staff manage service credit");
		}
		return UUID.fromString(actor.id());
	}

}
