package com.homeservice.api.assignment;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of assignment, {@code home-service.assignment.*} in {@code application.yaml}. No defaults
 * in code: every value is configuration, and every per-market value is ILLUSTRATIVE until the owner
 * sets it (assignment.yaml, CONFIGURATION; AGENTS.md section 5). The ranking weights are versioned
 * configuration instead ({@link RankingConfig}).
 * <p>
 * OPEN-QUESTION (P1.C0-C, Q5, Q11, Q12, Q20; https://github.com/zekariass/home-service/pull/50): the
 * travel buffer, the search radius, the distance rounding, the search rate limit, the search-point
 * offsets and redraw cap, the request-target retention and the work limits are business or privacy
 * rules the design leaves open. Placeholder: the contract's ILLUSTRATIVE values, per market.
 *
 * @param meetAndGreetExemptRiskTierCodes the catalogue risk tiers whose visits need no recorded
 * meet-and-greet (Design §3.2, §12.4; Q5). Fail-closed: every other tier code (enhanced-safeguarding,
 * any tier added later, any code the backend does not know) needs one, and a visit needs one when
 * either its recorded tier or the catalogue's current tier for the service needs one
 * @param maxConcurrentSearches candidate searches, and the slot assessments of assignment steps
 * ({@link CandidateSearch#assessForSlot}), that may run at once in this instance; each uses its own
 * connection plus, briefly, a second one, and they share the {@link ProviderChecks} pool's
 * connections, so this times two plus {@link ProviderChecks#THREADS} must leave room in the
 * connection pool ({@code spring.datasource.hikari.maximum-pool-size}), which start-up checks
 * @param searchAdmissionWait how long a search or assessment beyond {@code maxConcurrentSearches}
 * waits for a turn before it is answered with 503
 * @param illustrativeRankingSeed whether start-up publishes the contract's ILLUSTRATIVE ranking
 * weights as version 1 for every active market that has no ranking version yet
 * @param idempotencyKeyRetention how long the outcome of a request with an Idempotency-Key is kept
 * for its retries ({@code idempotencyKeyRetentionHours}, an API limit, fulfilment's)
 * @param idempotencyInProgressLease how long a key stays IN_PROGRESS for its first request before a
 * retry may take it over (a request that never finished, for example its instance stopped);
 * ILLUSTRATIVE, an engineering value well above a step's lock waits
 * @param markets the settings of each market, by market code
 */
@ConfigurationProperties("home-service.assignment")
record AssignmentProperties(Set<String> meetAndGreetExemptRiskTierCodes, int maxConcurrentSearches,
		Duration searchAdmissionWait, boolean illustrativeRankingSeed, Duration idempotencyKeyRetention,
		Duration idempotencyInProgressLease, Map<String, Market> markets) {

	AssignmentProperties {
		meetAndGreetExemptRiskTierCodes = Set.copyOf(Objects.requireNonNull(meetAndGreetExemptRiskTierCodes,
				"home-service.assignment.meet-and-greet-exempt-risk-tier-codes"));
		if (maxConcurrentSearches < 1) {
			throw new IllegalArgumentException("home-service.assignment.max-concurrent-searches is at least 1");
		}
		Objects.requireNonNull(searchAdmissionWait, "home-service.assignment.search-admission-wait");
		Objects.requireNonNull(idempotencyKeyRetention, "home-service.assignment.idempotency-key-retention");
		if (!idempotencyKeyRetention.isPositive()) {
			throw new IllegalArgumentException("home-service.assignment.idempotency-key-retention must be positive");
		}
		Objects.requireNonNull(idempotencyInProgressLease, "home-service.assignment.idempotency-in-progress-lease");
		if (!idempotencyInProgressLease.isPositive() || idempotencyInProgressLease.compareTo(idempotencyKeyRetention) >= 0) {
			throw new IllegalArgumentException(
					"home-service.assignment.idempotency-in-progress-lease must be positive and below the retention");
		}
		markets = Map.copyOf(Objects.requireNonNull(markets, "home-service.assignment.markets"));
	}

	/**
	 * One market's settings (assignment.yaml, CONFIGURATION).
	 *
	 * @param travelBuffer the buffer after every block (Q11), whole minutes
	 * @param candidateSearchDefaultRadiusMeters the radius of a search that names none (Q4)
	 * @param candidateSearchMaxRadiusMeters the largest radius a search may ask for (Q4)
	 * @param candidateDistanceRoundingMeters the step distances and the radius are rounded up to (Q12)
	 * @param candidateSearchesPerStaffPerHour searches one staff user may run in an hour (Q12)
	 * @param providerSearchPointMinOffsetMeters the least distance of a search point from the home (Q20)
	 * @param providerSearchPointMaxOffsetMeters the greatest distance of a search point from the home (Q20)
	 * @param providerSearchPointRedrawsPerYear redraws allowed per provider in any 365 days (Q20)
	 * @param requestTargetRetention how long a request target booking did not forget is kept (Q12)
	 * @param maxAssignedMinutesPerDay held and committed minutes per local day (Q5)
	 * @param maxAssignedMinutesPerWeek held and committed minutes per ISO week (Q5)
	 * @param offers how assignments are made and offered in the market
	 * @param jobs what an accepted provider sees of their jobs, and when
	 */
	record Market(Duration travelBuffer, int candidateSearchDefaultRadiusMeters, int candidateSearchMaxRadiusMeters,
			int candidateDistanceRoundingMeters, int candidateSearchesPerStaffPerHour,
			int providerSearchPointMinOffsetMeters, int providerSearchPointMaxOffsetMeters,
			int providerSearchPointRedrawsPerYear, Duration requestTargetRetention, int maxAssignedMinutesPerDay,
			int maxAssignedMinutesPerWeek, Offers offers, Jobs jobs) {

		Market {
			Objects.requireNonNull(offers, "home-service.assignment.markets.*.offers");
			Objects.requireNonNull(jobs, "home-service.assignment.markets.*.jobs");
			Objects.requireNonNull(travelBuffer, "home-service.assignment.markets.*.travel-buffer");
			if (travelBuffer.isNegative() || travelBuffer.toSecondsPart() != 0 || travelBuffer.toNanosPart() != 0) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.travel-buffer is whole minutes, zero or more");
			}
			positive(candidateDistanceRoundingMeters, "candidate-distance-rounding-meters");
			positive(candidateSearchDefaultRadiusMeters, "candidate-search-default-radius-meters");
			if (candidateSearchMaxRadiusMeters < candidateSearchDefaultRadiusMeters) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.candidate-search-max-radius-meters is at least the default radius");
			}
			positive(candidateSearchesPerStaffPerHour, "candidate-searches-per-staff-per-hour");
			positive(providerSearchPointMinOffsetMeters, "provider-search-point-min-offset-meters");
			if (providerSearchPointMaxOffsetMeters <= providerSearchPointMinOffsetMeters) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.provider-search-point-max-offset-meters is above the minimum offset");
			}
			if (providerSearchPointRedrawsPerYear < 0) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.provider-search-point-redraws-per-year must not be negative");
			}
			Objects.requireNonNull(requestTargetRetention, "home-service.assignment.markets.*.request-target-retention");
			if (!requestTargetRetention.isPositive()) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.request-target-retention must be positive");
			}
			positive(maxAssignedMinutesPerDay, "max-assigned-minutes-per-day");
			positive(maxAssignedMinutesPerWeek, "max-assigned-minutes-per-week");
		}

		private static void positive(int value, String name) {
			if (value <= 0) {
				throw new IllegalArgumentException("home-service.assignment.markets.*." + name + " must be positive");
			}
		}

		/** The travel buffer in whole minutes. */
		int travelBufferMinutes() {
			return (int) this.travelBuffer.toMinutes();
		}

		/** {@code meters} rounded up to a multiple of the rounding step. */
		int roundUp(int meters) {
			int step = this.candidateDistanceRoundingMeters;
			return ((meters + step - 1) / step) * step;
		}

	}

	/**
	 * How a market's assignments are made and offered (assignment.yaml, CONFIGURATION, JOB OFFERS,
	 * PAY SHOWN UP FRONT, TEAM SLOTS).
	 * <p>
	 * OPEN-QUESTION (P1.C0-C, Q6, Q9; https://github.com/zekariass/home-service/pull/50): the
	 * candidate hold, the hold while an override awaits approval, the cut-off before the start, the
	 * quiet hours and the pay book are business rules the design leaves open. Placeholder: the
	 * contract's ILLUSTRATIVE values. The response window's launch default of 30 minutes was decided
	 * by the owner (P1.C3-C Q1); P1.C3 moves it into the versioned assignment settings, per service.
	 *
	 * @param candidateHold how long a CANDIDATE_IDENTIFIED assignment holds the provider's time
	 * ({@code candidateHoldMinutes})
	 * @param overrideApprovalHold the same while an enhanced-tier override awaits its approval
	 * ({@code overrideApprovalHoldMinutes})
	 * @param responseWindow how long the provider has to answer once the window opens
	 * ({@code offerResponseWindowMinutes})
	 * @param responseCutoffBeforeStart how long before the start every window closes
	 * ({@code offerResponseCutoffMinutesBeforeStart})
	 * @param quietHoursStart the local time from which no offer is announced, and its window waits
	 * @param quietHoursEnd the local time at which the quiet hours end; equal to the start for none
	 * @param payBookKey the pay book whose version prices the pay shown ({@code payBookKey})
	 * @param maxTeamSize the most slots of an occurrence, the LEAD included (an API limit)
	 */
	record Offers(Duration candidateHold, Duration overrideApprovalHold, Duration responseWindow,
			Duration responseCutoffBeforeStart, LocalTime quietHoursStart, LocalTime quietHoursEnd, String payBookKey,
			int maxTeamSize) {

		Offers {
			positive(candidateHold, "candidate-hold");
			positive(overrideApprovalHold, "override-approval-hold");
			positive(responseWindow, "response-window");
			Objects.requireNonNull(responseCutoffBeforeStart, "home-service.assignment.markets.*.offers.response-cutoff-before-start");
			if (responseCutoffBeforeStart.isNegative()) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.offers.response-cutoff-before-start must not be negative");
			}
			Objects.requireNonNull(quietHoursStart, "home-service.assignment.markets.*.offers.quiet-hours-start");
			Objects.requireNonNull(quietHoursEnd, "home-service.assignment.markets.*.offers.quiet-hours-end");
			Objects.requireNonNull(payBookKey, "home-service.assignment.markets.*.offers.pay-book-key");
			if (maxTeamSize < 1) {
				throw new IllegalArgumentException("home-service.assignment.markets.*.offers.max-team-size is at least 1");
			}
		}

		private static void positive(Duration value, String name) {
			Objects.requireNonNull(value, "home-service.assignment.markets.*.offers." + name);
			if (!value.isPositive()) {
				throw new IllegalArgumentException("home-service.assignment.markets.*.offers." + name + " must be positive");
			}
		}

		/** Whether a local time is inside the quiet hours, which may run over midnight. */
		boolean quiet(LocalTime time) {
			if (this.quietHoursStart.equals(this.quietHoursEnd)) {
				return false;
			}
			if (this.quietHoursStart.isBefore(this.quietHoursEnd)) {
				return !time.isBefore(this.quietHoursStart) && time.isBefore(this.quietHoursEnd);
			}
			return !time.isBefore(this.quietHoursStart) || time.isBefore(this.quietHoursEnd);
		}

	}

	/**
	 * What a provider sees of their accepted jobs, and when (assignment.yaml, CUSTOMER DATA IN OFFERS
	 * AND JOBS, PROVIDER WITHDRAWAL).
	 * <p>
	 * Decided (owner, 2026-12-31, register C0-C Q13): a provider may withdraw until
	 * {@code lateWithdrawalBefore} before the start; a later withdrawal counts in their reliability
	 * record and is escalated at once. The value stays ILLUSTRATIVE, per market.
	 * <p>
	 * OPEN-QUESTION (P1.C0-C, Q8; https://github.com/zekariass/home-service/pull/50): when the
	 * job details are released, how long the app may keep them,
	 * what in a customer's notes counts as contact details, and how far a phone's clock may run ahead
	 * of the server's are privacy rules the design does not settle. Placeholder: the
	 * contract's ILLUSTRATIVE values; in the notes, every email address is masked, and so is every run
	 * of at least {@code notesPhoneMinDigits} digits (any script's decimal digits, with an optional
	 * leading plus and, between them, spaces of any kind, dots, commas, underscores, slashes,
	 * brackets or dashes of any kind, for example {@code 0911,234,567}, {@code 0911_234_567},
	 * {@code 0911–234–567} or Arabic-Indic digits); a run of fewer digits, such as a room number, is
	 * kept. A device time up to {@code recordedAtMaxClockSkew} ahead of the server is accepted
	 * (ILLUSTRATIVE, as fulfilment's {@code gpsFixMaxClockSkew}).
	 *
	 * @param detailsReleaseBefore how long before the start the details are released
	 * ({@code jobDetailsReleaseHoursBefore})
	 * @param detailsRetainAfterVisit how long after the end the app may keep them
	 * ({@code jobDetailsRetainAfterVisitHours})
	 * @param lateWithdrawalBefore a withdrawal this close to the start, or closer, is late: counted in
	 * the provider's reliability record and escalated at once ({@code lateWithdrawalHoursBefore})
	 * @param notesPhoneMinDigits the fewest digits of a run in the customer's notes that is masked as
	 * a phone number
	 * @param recordedAtMaxClockSkew how far a provider's device time ({@code recordedAt}) may be ahead
	 * of the server's before it is refused as in the future
	 */
	record Jobs(Duration detailsReleaseBefore, Duration detailsRetainAfterVisit, Duration lateWithdrawalBefore,
			int notesPhoneMinDigits, Duration recordedAtMaxClockSkew) {

		Jobs {
			notNegative(detailsReleaseBefore, "details-release-before");
			notNegative(detailsRetainAfterVisit, "details-retain-after-visit");
			notNegative(lateWithdrawalBefore, "late-withdrawal-before");
			notNegative(recordedAtMaxClockSkew, "recorded-at-max-clock-skew");
			if (notesPhoneMinDigits < 1) {
				throw new IllegalArgumentException(
						"home-service.assignment.markets.*.jobs.notes-phone-min-digits is at least 1");
			}
		}

		private static void notNegative(Duration value, String name) {
			Objects.requireNonNull(value, "home-service.assignment.markets.*.jobs." + name);
			if (value.isNegative()) {
				throw new IllegalArgumentException("home-service.assignment.markets.*.jobs." + name + " must not be negative");
			}
		}

	}

	/**
	 * The settings of a market.
	 * @throws IllegalStateException if the market has none: assignment is not configured there
	 */
	Market market(String code) {
		Market market = this.markets.get(code);
		if (market == null) {
			throw new IllegalStateException("home-service.assignment.markets." + code + " is not configured");
		}
		return market;
	}

}
