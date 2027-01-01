package com.homeservice.api.markets;

/**
 * A text of a settings section in one language, as staff edit it (markets.yaml AdminMarketText):
 * {@code needsReview} is true for an AI-written or unchecked translation until a native speaker
 * has checked it.
 */
public record SettingsText(String language, String text, Boolean needsReview) {

}
