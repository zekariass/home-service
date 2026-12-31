package com.homeservice.api.fulfilment;

import java.time.LocalDate;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The provider's published rating aggregate (fulfilment.yaml {@code MyProviderRatingSummary}; Q12):
 * never a single rating, its feedback, its customer or its date.
 * @param publishedOn the date of the last publication slot; null before the first
 * @param belowMinimumCount true when fewer than the minimum count of ratings contribute to the
 * overall average; then the band, the overall average and the aspects are absent
 * @param ratingCountBand the band the number of ratings falls in, never the number
 * @param overallAverage one decimal place, for example "4.6"
 * @param aspects the aspects with at least the minimum count of contributors
 */
public record ProviderRatingSummaryView(@Nullable LocalDate publishedOn, int periodDays, int minimumRatingCount,
		int batchSize, boolean belowMinimumCount, @Nullable CountBand ratingCountBand, @Nullable String overallAverage,
		List<AspectAverage> aspects) {

	public ProviderRatingSummaryView {
		aspects = List.copyOf(aspects);
	}

	/** A range the number of ratings falls in; {@code max} is null for the top band. */
	public record CountBand(int min, @Nullable Integer max) {
	}

	public record AspectAverage(String code, String average) {
	}

}
