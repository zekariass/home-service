package com.homeservice.api.fulfilment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of fulfilment, {@code home-service.fulfilment.*} in {@code application.yaml}. No defaults
 * in code: every value is configuration, and every per-market value is ILLUSTRATIVE until the owner
 * sets it (fulfilment.yaml, CONFIGURATION; AGENTS.md section 5). Markets are configured by their code,
 * so a new market is configuration only.
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q4, Q5, Q7; https://github.com/zekariass/home-service/pull/46): the
 * late check-in alert delay (the design's "15 minutes" is its configurable example), the check-in
 * and en-route windows, every wrong-code limit, the GPS rounding, freshness and retention values are
 * guard and privacy choices the design does not make. Placeholder: the contract's ILLUSTRATIVE
 * values, per market. There is deliberately no GPS radius: every GPS check-in is verified by a person
 * (Q5), so the distance is evidence only.
 *
 * @param idempotencyKeyRetention how long the outcome of a request with an Idempotency-Key is kept
 * for its retries ({@code idempotencyKeyRetentionHours}, an API limit)
 * @param idempotencyInProgressLease how long a key stays IN_PROGRESS for its first request before a
 * retry may take it over; ILLUSTRATIVE, an engineering value
 * @param completionPhotoRiskTierCodes the catalogue risk tiers whose services may have completion
 * photos at all (Design §3.2, §12.4; Q9). Fail-closed: every other tier code (enhanced-safeguarding,
 * any tier added later, any code the backend does not know) never has photos, and a visit has none
 * unless both its agreed (recorded) tier and the catalogue's current tier for the service are listed
 * @param markets the settings of each market, by market code
 */
@ConfigurationProperties("home-service.fulfilment")
record FulfilmentProperties(Duration idempotencyKeyRetention, Duration idempotencyInProgressLease,
		Set<String> completionPhotoRiskTierCodes, Map<String, Market> markets) {

	FulfilmentProperties {
		Objects.requireNonNull(idempotencyKeyRetention, "home-service.fulfilment.idempotency-key-retention");
		if (!idempotencyKeyRetention.isPositive()) {
			throw new IllegalArgumentException("home-service.fulfilment.idempotency-key-retention must be positive");
		}
		Objects.requireNonNull(idempotencyInProgressLease, "home-service.fulfilment.idempotency-in-progress-lease");
		if (!idempotencyInProgressLease.isPositive() || idempotencyInProgressLease.compareTo(idempotencyKeyRetention) >= 0) {
			throw new IllegalArgumentException(
					"home-service.fulfilment.idempotency-in-progress-lease must be positive and below the retention");
		}
		completionPhotoRiskTierCodes = Set.copyOf(Objects.requireNonNull(completionPhotoRiskTierCodes,
				"home-service.fulfilment.completion-photo-risk-tier-codes"));
		markets = Map.copyOf(Objects.requireNonNull(markets, "home-service.fulfilment.markets"));
	}

	/**
	 * One market's settings (fulfilment.yaml, CONFIGURATION), every one ILLUSTRATIVE.
	 *
	 * @param lateCheckInAlert after the occurrence's start, the LATE_CHECK_IN alert is raised when there
	 * is no check-in, and staff may mark the visit missed ({@code lateCheckInAlertMinutes}, Q7)
	 * @param checkInOpensBefore the check-in window opens this long before the start and closes at the
	 * end ({@code checkInOpensBeforeMinutes}, Q4)
	 * @param enRouteOpensBefore the lead may set off from this long before the start
	 * ({@code enRouteOpensBeforeMinutes}, Q2)
	 * @param checkInCodeMaxWrongAttempts wrong code or QR attempts on a visit within
	 * {@code checkInCodeLock} that lock code and QR check-in (Q4)
	 * @param checkInCodeLock how long that lock lasts, and the rolling period the attempts are counted
	 * in ({@code checkInCodeLockMinutes}, Q4)
	 * @param checkInCodeMaxWrongAttemptsPerVisit wrong attempts on a visit in total after which code and
	 * QR check-in are disabled for it (Q4)
	 * @param checkInCodeReviewAfterWrongAttempts an accepted code or QR check-in after at least this many
	 * wrong attempts raises CHECK_IN_AFTER_WRONG_CODES (Q4)
	 * @param providerWrongCodeAttemptsPerHour wrong attempts of one provider across all their visits in
	 * any hour (Q4)
	 * @param gpsCoordinateDecimalPlaces stored GPS coordinates are rounded to this many decimal places (Q5)
	 * @param gpsFixDelayedAfter a fix older than this when it arrives is accepted and flagged
	 * {@code delayed} ({@code gpsFixDelayedAfterMinutes}, Q5, Q6)
	 * @param gpsFixMaxClockSkew a fix taken more than this after it arrives is refused
	 * ({@code gpsFixMaxClockSkewMinutes}, Q5)
	 * @param gpsLocationRetention coordinates are deleted this long after their check-in is decided
	 * ({@code gpsLocationRetentionDays}, Q5)
	 * @param gpsLocationMaxRetention and at the latest this long after they were stored
	 * ({@code gpsLocationMaxRetentionDays}, Q5)
	 * @param noAccessReportAfter the lead may report no access from this long after the start
	 * ({@code noAccessReportAfterMinutes}, Q8)
	 * @param noAccessFeePercent the customer's fee for a confirmed no-access visit, in percent of the
	 * agreement's agreed price for one visit, 0 to 100 ({@code noAccessFeePercent}, D7, Q8)
	 * @param noAccessFeeRounding how that fee is rounded to the currency's minor unit (no default
	 * rounding exists; D7, Q8)
	 * @param completionPhotoServiceCategories the catalogue categories whose services may have
	 * completion photos ({@code completionPhotoServiceCategories}, Q9: cleaning)
	 * @param completionPhotoMaxCount at most this many completion photos per visit (Q9)
	 * @param ratingWindow the recipient may rate a completed visit for this long after its completion
	 * ({@code ratingWindowDays}, Q11)
	 * @param ratingAspects the market's rating aspect codes ({@code ratingAspects}, Q11)
	 * @param ratingSummaryMinimumCount an average of the provider's summary is shown only when at least
	 * this many ratings contribute to it (Q12)
	 * @param ratingSummaryBatchSize an average is republished only after this many net changes to its
	 * contributors (Q12)
	 * @param ratingSummaryPublicationDay the day of the week of the publication slot, in the market's
	 * time zone (Q12)
	 * @param ratingSummaryPublicationTime the local time of the publication slot (Q12)
	 * @param ratingSummaryPeriod the summary covers the ratings of visits completed this long before
	 * the publication ({@code providerRatingSummaryPeriodDays}, Q12)
	 * @param ratingCountBands the lower bounds of the bands the number of ratings is shown in, rising;
	 * the last band has no upper bound (Q12)
	 */
	record Market(Duration lateCheckInAlert, Duration checkInOpensBefore, Duration enRouteOpensBefore,
			int checkInCodeMaxWrongAttempts, Duration checkInCodeLock, int checkInCodeMaxWrongAttemptsPerVisit,
			int checkInCodeReviewAfterWrongAttempts, int providerWrongCodeAttemptsPerHour,
			int gpsCoordinateDecimalPlaces, Duration gpsFixDelayedAfter, Duration gpsFixMaxClockSkew,
			Duration gpsLocationRetention, Duration gpsLocationMaxRetention, Duration noAccessReportAfter,
			BigDecimal noAccessFeePercent, RoundingMode noAccessFeeRounding,
			List<String> completionPhotoServiceCategories, int completionPhotoMaxCount, Duration ratingWindow,
			List<String> ratingAspects, int ratingSummaryMinimumCount, int ratingSummaryBatchSize,
			DayOfWeek ratingSummaryPublicationDay, LocalTime ratingSummaryPublicationTime,
			Duration ratingSummaryPeriod, List<Integer> ratingCountBands) {

		Market {
			notNegative(lateCheckInAlert, "late-check-in-alert");
			notNegative(checkInOpensBefore, "check-in-opens-before");
			notNegative(enRouteOpensBefore, "en-route-opens-before");
			positive(checkInCodeMaxWrongAttempts, "check-in-code-max-wrong-attempts");
			positive(checkInCodeLock, "check-in-code-lock");
			if (checkInCodeMaxWrongAttemptsPerVisit < checkInCodeMaxWrongAttempts) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*."
						+ "check-in-code-max-wrong-attempts-per-visit is at least check-in-code-max-wrong-attempts");
			}
			positive(checkInCodeReviewAfterWrongAttempts, "check-in-code-review-after-wrong-attempts");
			positive(providerWrongCodeAttemptsPerHour, "provider-wrong-code-attempts-per-hour");
			if (gpsCoordinateDecimalPlaces < 0 || gpsCoordinateDecimalPlaces > 6) {
				throw new IllegalArgumentException(
						"home-service.fulfilment.markets.*.gps-coordinate-decimal-places is 0 to 6");
			}
			notNegative(gpsFixDelayedAfter, "gps-fix-delayed-after");
			notNegative(gpsFixMaxClockSkew, "gps-fix-max-clock-skew");
			positive(gpsLocationRetention, "gps-location-retention");
			positive(gpsLocationMaxRetention, "gps-location-max-retention");
			notNegative(noAccessReportAfter, "no-access-report-after");
			if (noAccessFeePercent == null || noAccessFeePercent.signum() < 0
					|| noAccessFeePercent.compareTo(BigDecimal.valueOf(100)) > 0) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*.no-access-fee-percent is 0 to 100");
			}
			Objects.requireNonNull(noAccessFeeRounding, "home-service.fulfilment.markets.*.no-access-fee-rounding");
			completionPhotoServiceCategories = List.copyOf(Objects.requireNonNull(completionPhotoServiceCategories,
					"home-service.fulfilment.markets.*.completion-photo-service-categories"));
			positive(completionPhotoMaxCount, "completion-photo-max-count");
			positive(ratingWindow, "rating-window");
			ratingAspects = List.copyOf(Objects.requireNonNull(ratingAspects, "home-service.fulfilment.markets.*.rating-aspects"));
			if (ratingAspects.stream().anyMatch(code -> !ASPECT.matcher(code).matches())
					|| ratingAspects.stream().distinct().count() != ratingAspects.size()) {
				throw new IllegalArgumentException(
						"home-service.fulfilment.markets.*.rating-aspects are distinct codes of the contract's form");
			}
			positive(ratingSummaryMinimumCount, "rating-summary-minimum-count");
			positive(ratingSummaryBatchSize, "rating-summary-batch-size");
			Objects.requireNonNull(ratingSummaryPublicationDay, "home-service.fulfilment.markets.*.rating-summary-publication-day");
			Objects.requireNonNull(ratingSummaryPublicationTime,
					"home-service.fulfilment.markets.*.rating-summary-publication-time");
			positive(ratingSummaryPeriod, "rating-summary-period");
			ratingCountBands = List
				.copyOf(Objects.requireNonNull(ratingCountBands, "home-service.fulfilment.markets.*.rating-count-bands"));
			for (int i = 0; i < ratingCountBands.size(); i++) {
				if (ratingCountBands.get(i) < 0 || (i > 0 && ratingCountBands.get(i) <= ratingCountBands.get(i - 1))) {
					throw new IllegalArgumentException(
							"home-service.fulfilment.markets.*.rating-count-bands rise from zero or more");
				}
			}
			if (ratingCountBands.isEmpty() || ratingCountBands.getFirst() > ratingSummaryMinimumCount) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*.rating-count-bands start at or below "
						+ "rating-summary-minimum-count");
			}
		}

		/** The contract's RatingAspectCode. */
		private static final Pattern ASPECT = Pattern.compile("[a-z][a-z0-9_-]{0,39}");

		private static void notNegative(@Nullable Duration value, String name) {
			if (value == null || value.isNegative()) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*." + name + " is zero or more");
			}
		}

		private static void positive(@Nullable Duration value, String name) {
			if (value == null || !value.isPositive()) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*." + name + " must be positive");
			}
		}

		private static void positive(int value, String name) {
			if (value <= 0) {
				throw new IllegalArgumentException("home-service.fulfilment.markets.*." + name + " must be positive");
			}
		}

	}

	/**
	 * One market's settings.
	 * @throws IllegalStateException if the market is not configured: fulfilment refuses to guess
	 * (fail-closed)
	 */
	Market market(String code) {
		Market market = this.markets.get(code);
		if (market == null) {
			throw new IllegalStateException("home-service.fulfilment.markets." + code + " is not configured");
		}
		return market;
	}

}
