package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The expiry of a service credit grant and its reminder (promotions.yaml Q17): the timer
 * {@code promotions.service-credit-expiry:<grantId>}, due at the grant's {@code expiresAt}, moves it
 * ACTIVE -expire-> EXPIRED (the HELD discounts that reserve it released first, what remains
 * forfeited) and publishes {@link ServiceCreditExpired}; the timer
 * {@code promotions.service-credit-expiry-reminder:<grantId>}, {@code creditExpiryReminderDays}
 * before, publishes {@link ServiceCreditExpiring} while the grant is ACTIVE with credit left. Each
 * handler runs in the timer's market and transaction and re-checks the grant first: one that is no
 * longer ACTIVE (used up, revoked) is left alone. Neither timer is ever cancelled.
 * <p>
 * <b>Locks.</b> The timer engine holds the timer's row while the handler runs. The expiry handler
 * only tries the grant's credit account (LOCK ORDER step 3, {@code SKIP LOCKED}): when a checkout,
 * a commit or staff hold it, the handler throws and the timer engine retries later, so it never
 * waits on a lock a request holds. Every other lock it takes (discount rows, grants) is taken only
 * by holders of that account lock, so it never waits on those either.
 */
@Configuration(proxyBeanMethods = false)
class ServiceCreditExpiry {

	@Bean
	TimerHandler promotionsServiceCreditExpiryHandler(ServiceCreditGrantRepository grants, PromotionCounters counters,
			ServiceCreditGrants lifecycle, PromotionRecords records, EntityManager entityManager) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ServiceCreditGrants.EXPIRY_ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID grantId = timer.target().id();
				grants.findById(grantId)
					.filter(grant -> grant.getStatus() == ServiceCreditGrantStatus.ACTIVE)
					.ifPresent(grant -> {
						Instant now = records.now();
						Instant expiresAt = grant.getExpiresAt();
						if (expiresAt == null || now.isBefore(expiresAt)) {
							throw new IllegalStateException("Grant " + grantId + " is not due to expire yet");
						}
						if (!counters.tryLockCreditAccount(grant.getCustomerId(), grant.getAmount().currency(), now)) {
							throw new CannotAcquireLockException(
									"The customer's credit account is busy; the expiry of grant " + grantId + " is retried");
						}
						entityManager.refresh(grant);
						if (grant.getStatus() != ServiceCreditGrantStatus.ACTIVE) {
							return;
						}
						lifecycle.changeStatus(grantId, ServiceCreditGrantLifecycle.Event.EXPIRE, PromotionRecords.system(),
								new ServiceCreditGrantLifecycle.Context(true, false), null, null);
						records.publish(
								new ServiceCreditExpired(UuidV7.next(), MarketScope.require(), grantId, grant.getCustomerId()));
					});
			}

		};
	}

	@Bean
	TimerHandler promotionsServiceCreditReminderHandler(ServiceCreditGrantRepository grants, PromotionRecords records) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ServiceCreditGrants.REMINDER_ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID grantId = timer.target().id();
				grants.findById(grantId)
					.filter(grant -> grant.getStatus() == ServiceCreditGrantStatus.ACTIVE)
					.filter(grant -> grant.getRemaining().isPositive())
					.ifPresent(grant -> {
						Instant expiresAt = grant.getExpiresAt();
						if (expiresAt != null && records.now().isBefore(expiresAt)) {
							records.publish(new ServiceCreditExpiring(UuidV7.next(), MarketScope.require(), grantId,
									grant.getCustomerId(), expiresAt));
						}
					});
			}

		};
	}

}
