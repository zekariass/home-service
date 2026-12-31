package com.homeservice.api.training;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** A lesson the provider app reports viewed; {@code viewedAt} is the device's claim. */
public record ViewedLesson(String lessonId, @Nullable Instant viewedAt) {
}
