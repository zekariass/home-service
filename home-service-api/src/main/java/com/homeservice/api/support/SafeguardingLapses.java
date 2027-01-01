package com.homeservice.api.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.provider.ProviderEligibilityChanged;
import com.homeservice.api.shared.access.SafeguardingClearanceLapsed;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.TrainingModuleCompleted;

/**
 * Lapses by time (support.yaml RE-VERIFICATION LAPSES; owner decision 2027-01-01: "a clearance that
 * lapses by time is treated like a revocation"). A police clearance or health check that expires, or
 * whose 12-month re-verification falls due (Q3), and a training completion with a re-verification
 * interval, stop clearing the provider on their lapse day (the clearance reads that from stored data
 * at once). In addition:
 * <ul>
 * <li>when a check or a training completion is recorded (the provider module's
 * {@code ProviderEligibilityChanged}, training's {@code TrainingModuleCompleted}), each of the
 * provider's lapse days gets two timers, in the listener's transaction, keyed by provider and day so
 * a repeat returns the same timer: the LAPSE at the start of the day, and the REMINDER
 * {@code clearanceLapseReminderDays} (30, ILLUSTRATIVE) days earlier;</li>
 * <li>the lapse timer publishes {@link SafeguardingClearanceLapsed}, and assignment releases the
 * provider from enhanced-tier visits starting on or after the lapse day for which they are no longer
 * cleared, as it does after a revocation; the visits stay open for staff to staff again, and nothing
 * is cancelled;</li>
 * <li>the reminder timer publishes {@link SafeguardingClearanceLapsing}, and {@link #on(SafeguardingClearanceLapsing)}
 * sends the provider notification {@value #REMINDER_TYPE} through the communications module, with the
 * event's ID as its idempotency key, so it is sent once.</li>
 * </ul>
 * Each handler re-checks that the day is still a lapse day of the provider (a renewal moves it, and
 * the old timer then does nothing). The handlers only read and publish: they write no row of this
 * module, so they take no lock beyond the timer's own.
 * <p>
 * OPEN-QUESTION (owner decision 2027-01-01, https://github.com/zekariass/home-service/pull/122): staff
 * are to be reminded as well, but the communications module has no staff recipient yet. Placeholder:
 * {@link SafeguardingClearanceLapsing} is published (IDs only) for a staff notice to hear once one
 * exists; staff see the dates in the provider's clearance ({@code validUntil}).
 */
@Component
class SafeguardingLapses {

	static final String LAPSE_ACTION = "support.clearance-lapse";

	static final String REMINDER_ACTION = "support.clearance-lapse-reminder";

	static final String REMINDER_TYPE = "support.safeguarding-clearance-lapsing";

	static final String SCHEDULING_CONSUMER = "support.clearance-lapse-timers";

	static final String TARGET_TYPE = "support.provider-clearance";

	static final String DAY = "lapseDay";

	private final SafeguardingClearances clearances;

	private final SafeguardingRequirements requirements;

	private final Timers timers;

	private final ProcessedEvents processed;

	private final ApplicationEventPublisher events;

	private final NotificationService notifications;

	private final Clock clock;

	SafeguardingLapses(SafeguardingClearances clearances, SafeguardingRequirements requirements, Timers timers,
			ProcessedEvents processed, ApplicationEventPublisher events, NotificationService notifications,
			Clock clock) {
		this.clearances = clearances;
		this.requirements = requirements;
		this.timers = timers;
		this.processed = processed;
		this.events = events;
		this.notifications = notifications;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(ProviderEligibilityChanged event) {
		this.processed.processOnce(SCHEDULING_CONSUMER, event, () -> schedule(event.providerId()));
	}

	@ApplicationModuleListener
	void on(TrainingModuleCompleted event) {
		this.processed.processOnce(SCHEDULING_CONSUMER, event, () -> schedule(event.providerId()));
	}

	/**
	 * Schedules the lapse and reminder timers of each of the provider's lapse days, with due times
	 * taken from stored data (the check's record and the market's configuration).
	 */
	void schedule(UUID providerId) {
		MarketScope.require();
		Optional<Integer> reminderDays = this.requirements.current()
			.map(SafeguardingRequirementsView::clearanceLapseReminderDays);
		TimerTarget target = TimerTarget.of(TARGET_TYPE, providerId);
		for (LocalDate day : this.clearances.lapseDays(providerId, false)) {
			Map<String, String> payload = Map.of(DAY, day.toString());
			this.timers.schedule(new TimerRequest(target, LAPSE_ACTION, this.clearances.startOf(day), payload,
					"support.clearance-lapse:" + providerId + ":" + day));
			if (reminderDays.isPresent()) {
				int days = reminderDays.get();
				this.timers.schedule(new TimerRequest(target, REMINDER_ACTION,
						this.clearances.startOf(day.minusDays(days)), payload,
						"support.clearance-lapse-reminder:" + providerId + ":" + day + ":" + days));
			}
		}
	}

	/** The lapse timer: still a lapse day of the provider (not renewed), so assignment is told. */
	void lapse(Timer timer) {
		UUID providerId = timer.target().id();
		LocalDate day = LocalDate.parse(timer.payload().get(DAY));
		if (!this.clearances.lapseDays(providerId, true).contains(day)) {
			return;
		}
		this.events.publishEvent(new SafeguardingClearanceLapsed(UuidV7.next(), MarketScope.require(), providerId,
				this.clearances.startOf(day)));
	}

	/** The reminder timer: the check still lapses on that day, and the day is still ahead. */
	void remind(Timer timer) {
		UUID providerId = timer.target().id();
		LocalDate day = LocalDate.parse(timer.payload().get(DAY));
		Instant lapsesAt = this.clearances.startOf(day);
		if (!lapsesAt.isAfter(this.clock.instant()) || !this.clearances.lapseDays(providerId, false).contains(day)) {
			return;
		}
		this.events.publishEvent(new SafeguardingClearanceLapsing(UuidV7.next(), MarketScope.require(), providerId, day));
	}

	/**
	 * Tells the provider that a safeguarding check lapses soon (notification {@value #REMINDER_TYPE},
	 * argument {@code lapseDate}, the market-local day). Dispatch is idempotent per event, type and
	 * recipient: a redelivered event sends nothing new. Names no check: the provider sees which in
	 * their app's checks.
	 */
	@ApplicationModuleListener
	void on(SafeguardingClearanceLapsing event) {
		this.notifications.dispatch(new NotificationRequest(event.eventId(), REMINDER_TYPE,
				Recipient.provider(event.providerId()), null,
				Map.of("lapseDate", TemplateArgument.date(event.lapsesOn()))));
	}

	/** The lapse timer's handler. */
	@Component
	static class LapseHandler implements TimerHandler {

		private final SafeguardingLapses lapses;

		LapseHandler(SafeguardingLapses lapses) {
			this.lapses = lapses;
		}

		@Override
		public String action() {
			return LAPSE_ACTION;
		}

		@Override
		public void handle(Timer timer) {
			this.lapses.lapse(timer);
		}

	}

	/** The reminder timer's handler. */
	@Component
	static class ReminderHandler implements TimerHandler {

		private final SafeguardingLapses lapses;

		ReminderHandler(SafeguardingLapses lapses) {
			this.lapses = lapses;
		}

		@Override
		public String action() {
			return REMINDER_ACTION;
		}

		@Override
		public void handle(Timer timer) {
			this.lapses.remind(timer);
		}

	}

}
