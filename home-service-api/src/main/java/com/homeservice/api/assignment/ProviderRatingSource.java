package com.homeservice.api.assignment;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * SPI: the published rating aggregate of providers, for the RATING component of the candidate
 * search (assignment.yaml, MODULE DEPENDENCIES "Ratings"; fulfilment Q12). Fulfilment implements it
 * with its batched provider summaries once it exists, so that assignment never calls fulfilment.
 * Without an implementation, RATING is neutral for everyone.
 */
public interface ProviderRatingSource {

	/**
	 * The published summary of each provider that has one, in the caller's market. A provider below
	 * the minimum number of ratings, or without any, is absent.
	 */
	Map<UUID, RatingSummary> summaries(Collection<UUID> providerIds);

	/**
	 * A provider's published rating: the average rounded to one decimal place, from 1 to 5, and the
	 * band the number of ratings falls in, never a single rating or the exact count.
	 * @param countBandMax absent for the top band
	 */
	record RatingSummary(BigDecimal average, int countBandMin, @Nullable Integer countBandMax) {

		public RatingSummary {
			Objects.requireNonNull(average, "average");
			if (average.scale() > 1 || average.compareTo(BigDecimal.ONE) < 0
					|| average.compareTo(BigDecimal.valueOf(5)) > 0) {
				throw new IllegalArgumentException("A published average is from 1 to 5, with one decimal place");
			}
			if (countBandMin < 0 || (countBandMax != null && countBandMax < countBandMin)) {
				throw new IllegalArgumentException("A count band runs from its minimum to its maximum");
			}
		}

	}

}
