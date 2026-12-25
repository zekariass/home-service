package com.homeservice.api.billing;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.shared.inbox.WebhookHandler;
import com.homeservice.api.shared.inbox.WebhookRedactor;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The payment core's timer handler and, per gateway adapter, its webhook handler and redactor. A
 * new adapter (Chapa, P1.D2) adds its two beans here.
 */
@Configuration(proxyBeanMethods = false)
class PaymentHandlers {

	/** An intent's expiry: see {@link PaymentService#expire}. */
	@Bean
	TimerHandler paymentIntentExpiryTimerHandler(PaymentService payments) {
		return new TimerHandler() {

			@Override
			public String action() {
				return PaymentService.EXPIRE_ACTION;
			}

			@Override
			public void handle(Timer timer) {
				payments.expire(timer.target().id());
			}

		};
	}

	/**
	 * An attempt's last verify call ({@link PaymentService#FINAL_VERIFY_ACTION}): asks for it, so the
	 * gateway is called by the verify listener after this short transaction, never while the timer's
	 * row is locked.
	 */
	@Bean
	TimerHandler paymentAttemptFinalVerifyTimerHandler(PaymentService payments) {
		return new TimerHandler() {

			@Override
			public String action() {
				return PaymentService.FINAL_VERIFY_ACTION;
			}

			@Override
			public void handle(Timer timer) {
				payments.finalVerificationDue(timer.target().id());
			}

		};
	}

	/** A payment link's expiry: see {@link PaymentLinkService#expire}. */
	@Bean
	TimerHandler paymentLinkExpiryTimerHandler(PaymentLinkService links) {
		return new TimerHandler() {

			@Override
			public String action() {
				return PaymentLinkService.EXPIRE_ACTION;
			}

			@Override
			public void handle(Timer timer) {
				links.expire(timer.target().id());
			}

		};
	}

	@Bean
	@Profile(FakePaymentGateway.PROFILES)
	WebhookHandler fakeGatewayWebhookHandler(FakePaymentGateway gateway, PaymentService payments) {
		return new GatewayWebhookHandler(gateway, payments);
	}

	@Bean
	@Profile(FakePaymentGateway.PROFILES)
	WebhookRedactor fakeGatewayWebhookRedactor(FakePaymentGateway gateway) {
		return new GatewayWebhookRedactor(gateway);
	}

}
