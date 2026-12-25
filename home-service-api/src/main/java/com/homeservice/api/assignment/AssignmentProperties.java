package com.homeservice.api.assignment;

import java.time.Duration;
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
 * @param maxConcurrentSearches candidate searches that may run at once in this instance; each uses
 * its own connection plus, briefly, a second one, and they share the {@link ProviderChecks} pool's
 * connections, so this times two plus {@link ProviderChecks#THREADS} must leave room in the
 * connection pool ({@code spring.datasource.hikari.maximum-pool-size}), which start-up checks
 * @param searchAdmissionWait how long a search beyond {@code maxConcurrentSearches} waits for a turn
 * before it is answered with 503
 * @param illustrativeRankingSeed whether start-up publishes the contract's ILLUSTRATIVE ranking
 * weights as version 1 for every active market that has no ranking version yet
 * @param markets the settings of each market, by market code
 */
@ConfigurationProperties("home-service.assignment")
record AssignmentProperties(Set<String> meetAndGreetExemptRiskTierCodes, int maxConcurrentSearches,
		Duration searchAdmissionWait, boolean illustrativeRankingSeed, Map<String, Market> markets) {

	AssignmentProperties {
		meetAndGreetExemptRiskTierCodes = Set.copyOf(Objects.requireNonNull(meetAndGreetExemptRiskTierCodes,
				"home-service.assignment.meet-and-greet-exempt-risk-tier-codes"));
		if (maxConcurrentSearches < 1) {
			throw new IllegalArgumentException("home-service.assignment.max-concurrent-searches is at least 1");
		}
		Objects.requireNonNull(searchAdmissionWait, "home-service.assignment.search-admission-wait");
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
	 */
	record Market(Duration travelBuffer, int candidateSearchDefaultRadiusMeters, int candidateSearchMaxRadiusMeters,
			int candidateDistanceRoundingMeters, int candidateSearchesPerStaffPerHour,
			int providerSearchPointMinOffsetMeters, int providerSearchPointMaxOffsetMeters,
			int providerSearchPointRedrawsPerYear, Duration requestTargetRetention, int maxAssignedMinutesPerDay,
			int maxAssignedMinutesPerWeek) {

		Market {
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
