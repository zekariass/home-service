package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A completed visit's report for the customer (fulfilment.yaml {@code CustomerVisitCompletion}). It
 * has no photos: completion photo uploads are not implemented yet (see {@code CustomerVisitService}).
 */
public record CustomerVisitCompletionView(UUID occurrenceId, Instant completedAt, @Nullable String noteForCustomer,
		@Nullable Instant confirmedAt) {
}
