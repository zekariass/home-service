package com.homeservice.api.training;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of the module library; {@code nextCursor} is absent on the last page. */
public record TrainingModulePage(List<TrainingModuleSummaryView> items, @Nullable String nextCursor) {
}
