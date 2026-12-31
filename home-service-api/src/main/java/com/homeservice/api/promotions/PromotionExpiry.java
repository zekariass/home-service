package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;

/**
 * The end of a promotion's validity (promotions.yaml decideAdminPromotion: "a timer ends it then"):
 * the timer {@code promotions.promotion-expiry:<promotionId>}, scheduled at approval and due at its
 * {@code validUntil}, makes an ACTIVE or PAUSED promotion ENDED (-expire->). Never cancelled: a
 * promotion ended by staff first is left alone. The handler only tries the promotion's row
 * ({@code SKIP LOCKED}) and throws when a request holds it, so the timer engine retries later.
 */
@Configuration(proxyBeanMethods = false)
class PromotionExpiry {

	static final String TARGET_TYPE = "promotions.promotion";

	static final String ACTION = "promotions.promotion-expiry";

	static TimerRequest timer(UUID promotionId, Instant validUntil) {
		return TimerRequest.of(TimerTarget.of(TARGET_TYPE, promotionId), ACTION, validUntil)
			.withIdempotencyKey(ACTION + ":" + promotionId);
	}

	@Bean
	TimerHandler promotionsPromotionExpiryHandler(PromotionRepository promotions, PromotionCounters counters,
			PromotionAdminService administration, EntityManager entityManager) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID promotionId = timer.target().id();
				if (promotions.findById(promotionId).isEmpty()) {
					return;
				}
				if (!counters.tryLockPromotion(promotionId)) {
					throw new CannotAcquireLockException(
							"Promotion " + promotionId + " is being changed; its expiry is retried");
				}
				promotions.findById(promotionId).ifPresent(promotion -> {
					entityManager.refresh(promotion);
					administration.expire(promotion);
				});
			}

		};
	}

}
