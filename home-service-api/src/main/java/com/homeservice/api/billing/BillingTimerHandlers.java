package com.homeservice.api.billing;

import java.util.function.Consumer;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The module's durable timers (P0.10). Each handler runs in the timer's market, inside the
 * transaction that marks the timer fired, and re-checks the record before it acts. None calls an
 * outside system: a reminder is an event that communications sends.
 */
@Configuration(proxyBeanMethods = false)
class BillingTimerHandlers {

	/** A payment reminder before the due date: see {@link InvoiceService#remind}. */
	@Bean
	TimerHandler invoiceReminderTimerHandler(InvoiceService invoices) {
		return handler(InvoiceService.REMIND_ACTION, timer -> invoices.remind(timer.target().id(),
				Integer.parseInt(timer.payload().getOrDefault(InvoiceService.REMINDER, "1"))));
	}

	/** The due date: see {@link InvoiceService#becomeDue}. */
	@Bean
	TimerHandler invoiceDueTimerHandler(InvoiceService invoices) {
		return handler(InvoiceService.DUE_ACTION, timer -> invoices.becomeDue(timer.target().id()));
	}

	/** The end of the grace period: see {@link InvoiceService#becomeOverdue}. */
	@Bean
	TimerHandler invoiceOverdueTimerHandler(InvoiceService invoices) {
		return handler(InvoiceService.OVERDUE_ACTION, timer -> invoices.becomeOverdue(timer.target().id()));
	}

	/** A billing schedule's next period: see {@link BillingService#issuePeriod}. */
	@Bean
	TimerHandler billingPeriodTimerHandler(BillingService billing) {
		return handler(BillingService.ISSUE_PERIOD_ACTION,
				timer -> billing.issuePeriod(timer.target().id(), Integer.parseInt(timer.payload().get(BillingService.PERIOD))));
	}

	private static TimerHandler handler(String action, Consumer<Timer> work) {
		return new TimerHandler() {

			@Override
			public String action() {
				return action;
			}

			@Override
			public void handle(Timer timer) {
				work.accept(timer);
			}

		};
	}

}
