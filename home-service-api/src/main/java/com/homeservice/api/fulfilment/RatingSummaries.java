package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.fulfilment.persistence.RatingQueries;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The providers' published rating summaries (fulfilment.yaml RATINGS AND FEEDBACK; Q12). A change to a
 * rating takes the lock (R) of every provider it counts for, then, when one of their averages has a
 * complete batch of net changes, schedules that provider's publication at the next fixed slot: the
 * timer {@code fulfilment.rating-summary-publication:<providerId>:<slotDate>} (repeating the key
 * returns the same timer). The slot's handler republishes every average whose batch is complete then.
 * Nothing is ever published in a rating's own transaction.
 * <p>
 * The handler only try-locks (R): it never waits on a request that holds it, and a request never
 * waits on the handler, because the request's timer insert is new or conflicts only on a committed
 * row ({@code ON CONFLICT DO NOTHING}), which never waits for its row lock. A busy lock is a retry.
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q12; https://github.com/zekariass/home-service/pull/46): a rating leaving
 * the period is a net change too, but nothing happens when it leaves: it is counted at the provider's
 * next rating change or publication, not on its own. Averages are rounded half up to one decimal
 * place, a display choice.
 */
@Component
class RatingSummaries {

	static final String ACTION = "fulfilment.rating-summary-publication";

	static final String SLOT_DATE = "slotDate";

	private final RatingQueries queries;

	private final VisitSettings settings;

	private final MarketService markets;

	private final Timers timers;

	RatingSummaries(RatingQueries queries, VisitSettings settings, MarketService markets, Timers timers) {
		this.queries = queries;
		this.settings = settings;
		this.markets = markets;
		this.timers = timers;
	}

	/** Step (R) for each provider, in ascending ID order. */
	@Transactional(propagation = Propagation.MANDATORY)
	void lock(Collection<UUID> providerIds) {
		providerIds.stream().sorted().distinct().forEach(this.queries::lockSummary);
	}

	/**
	 * After a change to the provider's ratings, under (R): schedules their publication at the next slot
	 * when one of their averages has a complete batch. One timer per provider and slot date: when it
	 * exists already, its stored due time stands (the publication time or the market's time zone may
	 * have changed since it was scheduled, AGENTS.md "take the due time from stored data"), and when
	 * that slot's publication has run, the batch waits for the following slot.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void changed(UUID providerId, Instant now) {
		FulfilmentProperties.Market market = this.settings.current();
		Map<String, Integer> changes = this.queries.netChanges(providerId, now.minus(market.ratingSummaryPeriod()));
		if (changes.values().stream().noneMatch(count -> count >= market.ratingSummaryBatchSize())) {
			return;
		}
		ZonedDateTime slot = nextSlot(now, this.markets.currentMarket().timeZone(), market);
		TimerTarget target = TimerTarget.of(FulfilmentRecords.RATING_SUMMARY, providerId);
		Map<String, Timer> scheduled = new HashMap<>();
		for (Timer timer : this.timers.findByTarget(target)) {
			if (timer.idempotencyKey() != null) {
				scheduled.put(timer.idempotencyKey(), timer);
			}
		}
		while (true) {
			LocalDate slotDate = slot.toLocalDate();
			String key = ACTION + ":" + providerId + ":" + slotDate;
			Timer existing = scheduled.get(key);
			if (existing == null) {
				this.timers.schedule(new TimerRequest(target, ACTION, slot.toInstant(),
						Map.of(SLOT_DATE, slotDate.toString()), key));
				return;
			}
			if (existing.status() == TimerStatus.SCHEDULED) {
				return;
			}
			slot = slot.plusWeeks(1);
		}
	}

	/**
	 * The slot's work, in the timer's transaction: republishes every average of the provider whose
	 * batch is complete now, as published at {@code slotDate}.
	 * @return how many averages were republished
	 * @throws RatingSummaryBusyException when a rating change holds (R): the timer retries
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	int publish(UUID providerId, LocalDate slotDate, Instant now) {
		if (!this.queries.tryLockSummary(providerId)) {
			throw new RatingSummaryBusyException();
		}
		FulfilmentProperties.Market market = this.settings.current();
		Instant periodStart = now.minus(market.ratingSummaryPeriod());
		int published = 0;
		for (Map.Entry<String, Integer> change : this.queries.netChanges(providerId, periodStart).entrySet()) {
			if (change.getValue() >= market.ratingSummaryBatchSize()) {
				this.queries.publish(providerId, change.getKey(), periodStart, slotDate, now);
				published++;
			}
		}
		return published;
	}

	/** The first publication slot strictly after {@code now}, in the market's time zone. */
	static ZonedDateTime nextSlot(Instant now, ZoneId zone, FulfilmentProperties.Market market) {
		LocalDateTime local = LocalDateTime.ofInstant(now, zone);
		ZonedDateTime slot = local.toLocalDate()
			.with(TemporalAdjusters.nextOrSame(market.ratingSummaryPublicationDay()))
			.atTime(market.ratingSummaryPublicationTime())
			.atZone(zone);
		return slot.toInstant().isAfter(now) ? slot : slot.plusWeeks(1);
	}

	/** (R) is held by a rating change: the publication retries. */
	static final class RatingSummaryBusyException extends RuntimeException {

		RatingSummaryBusyException() {
			super("rating summary lock busy");
		}

	}

}
