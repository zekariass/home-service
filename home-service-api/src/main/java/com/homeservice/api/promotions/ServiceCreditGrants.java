package com.homeservice.api.promotions;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Creating service credit grants and changing their status (promotions.yaml STATE MACHINES,
 * service credit grant), for every path: the published API, goodwill, approval, revocation and
 * expiry. The caller holds the grant's credit account (LOCK ORDER step 3) and read the grant after
 * taking it. A status change releases the HELD discounts that reserve the grant first, when its row
 * says so (their rows, then the grants they reserve, step 5), then locks the grant (step 5) and
 * records the history last (step 7). An ACTIVE grant has its expiry timer and, while it is still
 * ahead, its reminder timer; neither is ever cancelled: each re-checks the grant and does nothing
 * once it is no longer ACTIVE.
 */
@Component
class ServiceCreditGrants {

	static final String TARGET_TYPE = "promotions.service-credit-grant";

	static final String EXPIRY_ACTION = "promotions.service-credit-expiry";

	static final String REMINDER_ACTION = "promotions.service-credit-expiry-reminder";

	private final ServiceCreditGrantRepository grants;

	private final PromotionCounters counters;

	private final DiscountReleases releases;

	private final DiscountChecks checks;

	private final PromotionRecords records;

	private final Timers timers;

	private final EntityManager entityManager;

	ServiceCreditGrants(ServiceCreditGrantRepository grants, PromotionCounters counters, DiscountReleases releases,
			DiscountChecks checks, PromotionRecords records, Timers timers, EntityManager entityManager) {
		this.grants = grants;
		this.counters = counters;
		this.releases = releases;
		this.checks = checks;
		this.records = records;
		this.timers = timers;
		this.entityManager = entityManager;
	}

	/** The grant's expiry timer, due at its stored {@code expiresAt}. */
	static TimerRequest expiryTimer(UUID grantId, Instant expiresAt) {
		return TimerRequest.of(TimerTarget.of(TARGET_TYPE, grantId), EXPIRY_ACTION, expiresAt)
			.withIdempotencyKey(EXPIRY_ACTION + ":" + grantId);
	}

	/** The grant's reminder timer, {@code creditExpiryReminderDays} before its expiry. */
	static TimerRequest reminderTimer(UUID grantId, Instant remindAt) {
		return TimerRequest.of(TimerTarget.of(TARGET_TYPE, grantId), REMINDER_ACTION, remindAt)
			.withIdempotencyKey(REMINDER_ACTION + ":" + grantId);
	}

	/**
	 * Stores a new grant with its first history entry; an ACTIVE one gets its timers and its event.
	 * The caller holds its account's lock.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	ServiceCreditGrantEntity create(ServiceCreditGrantEntity grant, Actor actor, String source) {
		ServiceCreditGrantEntity saved = this.grants.saveAndFlush(grant);
		boolean active = saved.getStatus() == ServiceCreditGrantStatus.ACTIVE;
		this.records.recordCreated(ServiceCreditGrantLifecycle.RECORD_TYPE, saved.id(), saved.getStatus(),
				active ? ServiceCreditGrantLifecycle.GRANT_EVENT : ServiceCreditGrantLifecycle.REQUEST_EVENT, actor,
				source);
		if (active) {
			activated(saved);
		}
		return saved;
	}

	/**
	 * Every status change of a grant but its use-up (which commits make, {@link CreditReservations}):
	 * the table's row (a rejection is a 409, before anything is written), the HELD discounts that
	 * reserve it released when the row says so, the grant locked and changed, the flush, and the
	 * history last. The caller holds the account's lock and has checked the grant's lockVersion.
	 * @param reason a revocation's reason
	 * @param note the staff note, kept on the grant (never in the history)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event> changeStatus(UUID grantId,
			ServiceCreditGrantLifecycle.Event event, Actor actor, ServiceCreditGrantLifecycle.Context context,
			@Nullable RevocationReason reason, @Nullable String note) {
		ServiceCreditGrantEntity read = this.grants.findById(grantId)
			.orElseThrow(() -> new ServiceCreditGrantNotFoundException(grantId));
		TransitionResult<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event> result = PromotionRecords
			.apply(ServiceCreditGrantLifecycle.TABLE, read.getStatus(), event, actor, context);
		if (result.sideEffects().contains(ServiceCreditGrantLifecycle.RELEASE_HOLDS)) {
			this.releases.release(this.counters.heldDiscountsReserving(grantId), DiscountReleaseReason.CREDIT_UNAVAILABLE,
					InvoiceDiscountLifecycle.Event.INVALIDATE, PromotionRecords.system());
		}
		ServiceCreditGrantEntity grant = Objects.requireNonNull(
				PromotionRecords.lockFresh(this.entityManager, ServiceCreditGrantEntity.class, grantId), "grant");
		Instant now = this.records.now();
		switch (event) {
			case APPROVE -> grant.recordApproval(result.to(), UUID.fromString(actor.id()), now);
			case REJECT -> grant.recordRejection(result.to(), UUID.fromString(actor.id()), now);
			case EXPIRE, REVOKE -> grant.recordEnd(result.to(), reason, now);
			case USE_UP -> grant.recordUsedUp(result.to());
		}
		grant.noteByStaff(note);
		this.grants.flush();
		if (result.sideEffects().contains(ServiceCreditGrantLifecycle.SCHEDULE_EXPIRY)) {
			activated(grant);
		}
		this.records.recordTransition(ServiceCreditGrantLifecycle.RECORD_TYPE, grantId, result,
				PromotionRecords.sourceOf(actor), (reason == null) ? null : reason.name());
		return result;
	}

	/** An ACTIVE grant's timers and event. */
	private void activated(ServiceCreditGrantEntity grant) {
		Instant expiresAt = Objects.requireNonNull(grant.getExpiresAt(), "expiresAt");
		this.timers.schedule(expiryTimer(grant.id(), expiresAt));
		this.checks.market().ifPresent(market -> {
			Instant remindAt = expiresAt.minus(Duration.ofDays(market.creditExpiryReminderDays()));
			if (remindAt.isAfter(this.records.now())) {
				this.timers.schedule(reminderTimer(grant.id(), remindAt));
			}
		});
		this.records.publish(new ServiceCreditGranted(UuidV7.next(), MarketScope.require(), grant.id(),
				grant.getCustomerId(), grant.getSource()));
	}

}
