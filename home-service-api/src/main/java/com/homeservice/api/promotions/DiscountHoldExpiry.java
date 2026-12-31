package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;

/**
 * The lapse of a held discount (promotions.yaml USAGE LIMITS, Q9): the timer
 * {@code promotions.discount-hold-expiry:<discountId>}, scheduled with the hold and due at its
 * {@code heldUntil}, releases it (HELD -expire-> RELEASED, {@code HOLD_EXPIRED}) and gives its use
 * back. Its handler runs in the timer's market and transaction and re-checks the discount first:
 * one that is no longer HELD (committed or released meanwhile) is left alone. The timer is never
 * cancelled, so it always fires.
 * <p>
 * <b>Locks.</b> The timer engine holds the timer's row while the handler runs. The handler only
 * tries the payer's credit account (LOCK ORDER step 3, {@code SKIP LOCKED}): when a checkout holds
 * it, the handler throws and the timer engine retries later, so it never waits on a lock a request
 * holds.
 */
@Configuration(proxyBeanMethods = false)
class DiscountHoldExpiry {

	static final String TARGET_TYPE = "promotions.invoice-discount";

	static final String ACTION = "promotions.discount-hold-expiry";

	/** The discount's one hold-expiry timer, due at its stored {@code heldUntil}. */
	static TimerRequest timer(InvoiceDiscountEntity discount) {
		return TimerRequest.of(TimerTarget.of(TARGET_TYPE, discount.id()), ACTION, discount.getHeldUntil())
			.withIdempotencyKey(ACTION + ":" + discount.id());
	}

	@Bean
	TimerHandler promotionsDiscountHoldExpiryHandler(InvoiceDiscountRepository discounts, PromotionCounters counters,
			DiscountReleases releases, PromotionRecords records) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID discountId = timer.target().id();
				discounts.findById(discountId)
					.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.HELD)
					.ifPresent(discount -> {
						Instant now = records.now();
						if (now.isBefore(discount.getHeldUntil())) {
							throw new IllegalStateException("Discount " + discountId + " is not due to lapse yet");
						}
						if (!counters.tryLockCreditAccount(discount.getPayerCustomerId(), discount.getAmount().currency(),
								now)) {
							throw new CannotAcquireLockException("The payer's checkout is busy; the lapse of discount "
									+ discountId + " is retried");
						}
						releases.release(List.of(discountId), DiscountReleaseReason.HOLD_EXPIRED,
								InvoiceDiscountLifecycle.Event.EXPIRE, PromotionRecords.system());
					});
			}

		};
	}

}
