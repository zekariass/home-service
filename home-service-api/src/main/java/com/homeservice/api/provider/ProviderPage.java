package com.homeservice.api.provider;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of providers, with the cursor of the next one (absent on the last page). */
public record ProviderPage(List<ProviderSummaryView> items, @Nullable String nextCursor) {
}
