package com.homeservice.api.markets;

import java.util.List;

/**
 * The {@code phone} section (markets.yaml PhoneSettingsContent): the numbering regions whose
 * numbers are the market's own, the first giving the national form. Formats and validation come
 * from the phone numbering metadata for these regions, never from code.
 */
public record PhoneSettings(String section, List<String> numberingRegions) implements MarketSettingsContent {

}
