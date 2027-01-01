package com.homeservice.api.markets;

import java.util.List;

/**
 * The {@code invoice-numbering} section (markets.yaml InvoiceNumberingSettingsContent). Modelled so
 * versions read back as the contract says; writes are refused until its validation is built
 * (P1.Y1-2b).
 * <p>
 * OPEN-QUESTION: P1.Y0-C Q7 and decision D6 (invoice numbers), https://github.com/zekariass/home-service/pull/109.
 */
public record InvoiceNumberingSettings(String section, Boolean illustrative, List<NumberSeries> series)
		implements MarketSettingsContent {

	/** AdminNumberSeries. */
	public record NumberSeries(Kind series, String prefix, Integer minimumDigits, Long firstNumber) {

	}

	public enum Kind {

		INVOICE, CREDIT_NOTE

	}

}
