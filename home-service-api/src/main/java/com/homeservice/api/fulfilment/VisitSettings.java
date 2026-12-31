package com.homeservice.api.fulfilment;

import java.time.Instant;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/** The current market's fulfilment settings ({@link FulfilmentProperties}) and the windows they make. */
@Component
class VisitSettings {

	private final FulfilmentProperties properties;

	private final MarketService markets;

	VisitSettings(FulfilmentProperties properties, MarketService markets) {
		this.properties = properties;
		this.markets = markets;
	}

	/** The current market's settings. */
	FulfilmentProperties.Market current() {
		return this.properties.market(this.markets.currentMarket().code());
	}

	/** The windows of an occurrence, from its stored start and end and the market's settings. */
	Windows windows(OccurrenceView occurrence) {
		FulfilmentProperties.Market market = current();
		return new Windows(occurrence.startsAt().minus(market.checkInOpensBefore()), occurrence.endsAt(),
				occurrence.startsAt().minus(market.enRouteOpensBefore()),
				occurrence.startsAt().plus(market.lateCheckInAlert()),
				occurrence.startsAt().plus(market.noAccessReportAfter()));
	}

	/**
	 * The windows of one occurrence (fulfilment.yaml CONFIGURATION, Q4, Q7).
	 * @param checkInOpensAt the check-in window opens ({@code checkInOpensBeforeMinutes} before the start)
	 * @param checkInClosesAt and closes, at the end
	 * @param enRouteOpensAt the lead may set off from then
	 * @param lateAt the LATE_CHECK_IN alert time, from which staff may also mark the visit missed
	 * @param noAccessOpensAt the lead may report no access from then until the check-in window closes
	 * ({@code noAccessReportAfterMinutes}, Q8)
	 */
	record Windows(Instant checkInOpensAt, Instant checkInClosesAt, Instant enRouteOpensAt, Instant lateAt,
			Instant noAccessOpensAt) {

		boolean noAccessOpen(Instant now) {
			return !now.isBefore(this.noAccessOpensAt) && !now.isAfter(this.checkInClosesAt);
		}

		boolean checkInOpen(Instant now) {
			return !now.isBefore(this.checkInOpensAt) && !now.isAfter(this.checkInClosesAt);
		}

		boolean enRouteOpen(Instant now) {
			return !now.isBefore(this.enRouteOpensAt);
		}

		boolean missedOpen(Instant now) {
			return !now.isBefore(this.lateAt);
		}

		boolean late(Instant checkedInAt) {
			return checkedInAt.isAfter(this.lateAt);
		}

	}

}
