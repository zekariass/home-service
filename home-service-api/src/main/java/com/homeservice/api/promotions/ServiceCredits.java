package com.homeservice.api.promotions;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * Service credit, the promotions module's published API for it (promotions.yaml THE CREDIT BALANCE
 * LIVES IN PROMOTIONS; CREDITS NEVER BECOME CASH): another module grants a customer credit through
 * {@link #grant}, never by writing promotions' tables, and the balances are read here. There is no
 * method that pays credit out: credit only becomes a SERVICE_CREDIT credit note on an unpaid invoice
 * of the customer who holds it, at checkout.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's market and needs one
 * ({@link MarketScope#require()}); a customer of another market has no credit here. Amounts are in
 * the market's currency.
 * <p>
 * <b>Locks.</b> A grant takes the customer's credit account (LOCK ORDER step 3) and nothing of
 * another module: support's guarantee remedy calls it after support's own locks, and promotions
 * never calls support.
 */
@Service
public class ServiceCredits {

	/** The sources another module may grant through {@link #grant}. */
	static final Set<ServiceCreditSource> PUBLISHED_SOURCES = EnumSet.of(ServiceCreditSource.GUARANTEE);

	/** The statuses a customer sees (never a pending or rejected goodwill request). */
	static final Set<ServiceCreditGrantStatus> SHOWN_TO_CUSTOMER = EnumSet.of(ServiceCreditGrantStatus.ACTIVE,
			ServiceCreditGrantStatus.EXHAUSTED, ServiceCreditGrantStatus.EXPIRED, ServiceCreditGrantStatus.REVOKED);

	/**
	 * The idempotency key of the credit for a paid visit an unpaid hold took away: one grant per
	 * visit (Plan P1.R1-3).
	 */
	static final String HELD_VISIT_KEY_PREFIX = "unpaid-hold:";

	private static final int MAX_KEY_LENGTH = 100;

	private final ServiceCreditGrantRepository grants;

	private final PromotionCounters counters;

	private final ServiceCreditGrants lifecycle;

	private final DiscountChecks checks;

	private final PromotionRecords records;

	ServiceCredits(ServiceCreditGrantRepository grants, PromotionCounters counters, ServiceCreditGrants lifecycle,
			DiscountChecks checks, PromotionRecords records) {
		this.grants = grants;
		this.counters = counters;
		this.lifecycle = lifecycle;
		this.checks = checks;
		this.records = records;
	}

	/**
	 * Grants the customer service credit, ACTIVE at once, expiring after the market's period for the
	 * source (promotions.yaml CONFIGURATION, Q17). The same key returns the first grant.
	 * <p>
	 * For support's guarantee remedies (P1.V0-C). No campaign grants credit at launch (Q20, decided
	 * with D13), so only {@link ServiceCreditSource#GUARANTEE} is accepted (expiring after
	 * {@code guaranteeCreditExpiryDays}); referral rewards and restores are promotions' own grants,
	 * goodwill is staff's.
	 * @param amount positive, in the market's currency at its exact decimals
	 * @param sourceReference the record the credit comes from, for example support's guarantee claim
	 * @param idempotencyKey 1 to 100 characters, unique per market and source
	 * @return the grant, ACTIVE (or as it is now, for a repeated key)
	 * @throws IllegalArgumentException for another source, an amount that is not positive, in another
	 * currency or with more decimals than the currency has, or a key out of bounds
	 * @throws IllegalStateException if the market takes no service credit (no promotions settings),
	 * or the key was used with another customer, amount or reference
	 */
	@Transactional
	public ServiceCreditGrantView grant(UUID customerId, Money amount, ServiceCreditSource source,
			UUID sourceReference, String idempotencyKey) {
		if (!PUBLISHED_SOURCES.contains(source)) {
			throw new IllegalArgumentException("Another module grants " + PUBLISHED_SOURCES + " credit only");
		}
		return systemGrant(customerId, amount, source, sourceReference, idempotencyKey);
	}

	/**
	 * Grants the credit for a paid visit of a recurring plan that its unpaid hold took away
	 * ({@code HeldVisitCredits}; decided by the owner, 2027-01-01, PR #128 open question 2), once per
	 * visit: the key is {@value #HELD_VISIT_KEY_PREFIX} and the visit's ID, and the visit is the
	 * grant's source reference.
	 * <p>
	 * OPEN-QUESTION (Plan P1.R1-3, https://github.com/zekariass/home-service/pull/128; Q17: "expiry
	 * depends on the source"): no expiry is decided for this credit. Placeholder: it expires after
	 * the market's {@code guaranteeCreditExpiryDays} (ILLUSTRATIVE, 90 days), the period of the
	 * other credit the system grants for a service the customer did not get.
	 * @param amount the plan's per-visit price, in the market's currency at its exact decimals
	 * @throws IllegalArgumentException and IllegalStateException as {@link #grant}
	 */
	@Transactional
	ServiceCreditGrantView grantHeldVisit(UUID customerId, Money amount, UUID occurrenceId) {
		return systemGrant(customerId, amount, ServiceCreditSource.HELD_VISIT, occurrenceId,
				HELD_VISIT_KEY_PREFIX + occurrenceId);
	}

	private ServiceCreditGrantView systemGrant(UUID customerId, Money amount, ServiceCreditSource source,
			UUID sourceReference, String idempotencyKey) {
		MarketScope.require();
		Objects.requireNonNull(customerId, "customerId");
		Objects.requireNonNull(sourceReference, "sourceReference");
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			throw new IllegalArgumentException("An idempotency key is 1 to " + MAX_KEY_LENGTH + " characters");
		}
		PromotionsProperties.Market market = this.checks.market()
			.orElseThrow(() -> new IllegalStateException("The market takes no service credit"));
		CurrencyDefinition currency = this.records.currency(this.records.market().defaultCurrency().code());
		if (!amount.currency().equals(currency.code()) || !amount.isPositive() || !amount.isAlignedTo(currency)) {
			throw new IllegalArgumentException("A grant is a positive amount in " + currency.code() + " at its decimals");
		}
		Instant now = this.records.now();
		// Step 3: the customer's credit account, then the key.
		UUID accountId = this.counters.lockCreditAccount(customerId, currency.code(), now);
		var existing = this.grants.findBySourceAndIdempotencyKey(source, idempotencyKey);
		if (existing.isPresent()) {
			ServiceCreditGrantEntity first = existing.get();
			if (!first.getCustomerId().equals(customerId) || !first.getAmount().equals(amount)
					|| !sourceReference.equals(first.getSourceReference())) {
				throw new IllegalStateException("The idempotency key was used for another grant");
			}
			return PromotionViews.grant(first);
		}
		// GUARANTEE, and HELD_VISIT until its own period is decided (grantHeldVisit).
		ServiceCreditGrantEntity grant = new ServiceCreditGrantEntity(accountId, customerId, source, amount, currency,
				market.guaranteeCreditExpiryDays(), now, null, null, sourceReference, idempotencyKey, null);
		return PromotionViews.grant(this.lifecycle.create(grant, PromotionRecords.system(), PromotionRecords.SYSTEM_SOURCE));
	}

	/**
	 * The customer's credit as they see it (getMyServiceCredits): what they can spend, what is held,
	 * the next expiry, and the grants ACTIVE, EXHAUSTED, EXPIRED or REVOKED, those that have finished
	 * only if created within {@code listedGrantDays}, newest first.
	 */
	@Transactional(readOnly = true)
	public ServiceCreditsView forCustomer(UUID customerId) {
		MarketScope.require();
		Instant now = this.records.now();
		int listedDays = this.checks.market().map(PromotionsProperties.Market::listedGrantDays).orElse(0);
		Instant listedSince = now.minus(Duration.ofDays(listedDays));
		return view(customerId, grant -> SHOWN_TO_CUSTOMER.contains(grant.getStatus())
				&& (grant.getStatus() == ServiceCreditGrantStatus.ACTIVE
						|| !Objects.requireNonNull(grant.getCreatedAt(), "createdAt").isBefore(listedSince)),
				now);
	}

	/** The customer's credit and every grant, for staff (getAdminCustomerServiceCredits). */
	@Transactional(readOnly = true)
	public ServiceCreditsView forStaff(UUID customerId) {
		MarketScope.require();
		return view(customerId, grant -> true, this.records.now());
	}

	/** What the customer can spend now, in the market's currency (the checkout's {@code creditAvailable}). */
	@Transactional(readOnly = true)
	public Money available(UUID customerId) {
		MarketScope.require();
		String currency = this.records.market().defaultCurrency().code();
		return this.grants.findSpendable(customerId, currency, this.records.now())
			.stream()
			.map(ServiceCreditGrantEntity::available)
			.reduce(Money.zero(currency), Money::plus);
	}

	private ServiceCreditsView view(UUID customerId, java.util.function.Predicate<ServiceCreditGrantEntity> listed,
			Instant now) {
		String currency = this.records.market().defaultCurrency().code();
		List<ServiceCreditGrantEntity> all = this.grants.findByCustomerIdOrderByIdDesc(customerId)
			.stream()
			.filter(grant -> grant.getAmount().currency().equals(currency))
			.toList();
		List<ServiceCreditGrantEntity> spendable = all.stream().filter(grant -> spendable(grant, now)).toList();
		Money available = spendable.stream().map(ServiceCreditGrantEntity::available).reduce(Money.zero(currency), Money::plus);
		Money held = spendable.stream().map(ServiceCreditGrantEntity::getHeld).reduce(Money.zero(currency), Money::plus);
		ServiceCreditsView.Expiry next = nextExpiry(spendable, currency);
		return new ServiceCreditsView(customerId, available, held, next,
				all.stream().filter(listed).map(PromotionViews::grant).toList());
	}

	/** ACTIVE, before its expiry, with something remaining. */
	static boolean spendable(ServiceCreditGrantEntity grant, Instant now) {
		Instant expiresAt = grant.getExpiresAt();
		return grant.getStatus() == ServiceCreditGrantStatus.ACTIVE && expiresAt != null && now.isBefore(expiresAt)
				&& grant.getRemaining().isPositive();
	}

	/** What remains of the grants that expire soonest, and when. */
	static ServiceCreditsView.@Nullable Expiry nextExpiry(List<ServiceCreditGrantEntity> spendable, String currency) {
		Instant soonest = spendable.stream()
			.map(ServiceCreditGrantEntity::getExpiresAt)
			.filter(Objects::nonNull)
			.map(Objects::requireNonNull)
			.min(Comparator.naturalOrder())
			.orElse(null);
		if (soonest == null) {
			return null;
		}
		Money amount = spendable.stream()
			.filter(grant -> soonest.equals(grant.getExpiresAt()))
			.map(ServiceCreditGrantEntity::getRemaining)
			.reduce(Money.zero(currency), Money::plus);
		return new ServiceCreditsView.Expiry(amount, soonest);
	}

}
