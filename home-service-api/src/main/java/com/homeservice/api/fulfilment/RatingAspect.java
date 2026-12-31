package com.homeservice.api.fulfilment;

/** One aspect's score in a rating (fulfilment.yaml {@code RatingAspectScore}). */
public record RatingAspect(String code, int score) {
}
