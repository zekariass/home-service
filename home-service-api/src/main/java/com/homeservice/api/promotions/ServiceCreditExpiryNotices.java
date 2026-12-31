package com.homeservice.api.promotions;

import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.money.Money;

/**
 * Tells the customer that service credit expires soon (promotions.yaml Q17: a reminder before
 * expiry), through the communications module: notification type {@value #TYPE}, with the credit
 * left, its currency and the market-local expiry date. Runs after the reminder timer's commit, in
 * the event's market; the dispatch is idempotent per event, so a redelivered event sends once.
 * Nothing is sent for a grant that is no longer ACTIVE or has nothing left. The texts are each
 * market's notification templates (seeded by promotions' market migrations).
 */
@Component
class ServiceCreditExpiryNotices {

	static final String TYPE = "promotions.service-credit-expiring";

	private final ServiceCreditGrantRepository grants;

	private final NotificationService notifications;

	private final PromotionRecords records;

	ServiceCreditExpiryNotices(ServiceCreditGrantRepository grants, NotificationService notifications,
			PromotionRecords records) {
		this.grants = grants;
		this.notifications = notifications;
		this.records = records;
	}

	@ApplicationModuleListener
	void on(ServiceCreditExpiring event) {
		this.grants.findById(event.grantId())
			.filter(grant -> grant.getStatus() == ServiceCreditGrantStatus.ACTIVE)
			.filter(grant -> grant.getRemaining().isPositive())
			.ifPresent(grant -> {
				Money left = grant.getRemaining();
				int decimals = this.records.currency(left.currency()).exponent();
				LocalDate expiryDate = LocalDate.ofInstant(event.expiresAt(), this.records.market().timeZone());
				this.notifications.dispatch(new NotificationRequest(event.eventId(), TYPE,
						Recipient.customer(event.customerId()), null,
						Map.of("amount", TemplateArgument.text(left.amount().setScale(decimals, RoundingMode.UNNECESSARY)
							.toPlainString()), "currency", TemplateArgument.text(left.currency()), "expiryDate",
								TemplateArgument.date(expiryDate))));
			});
	}

}
