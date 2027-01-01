package com.homeservice.api.markets;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * SPI: AUTOMATIC Market Pack items that another module evaluates (markets.yaml, MARKET PACK),
 * implemented as a bean in the owning module (billing's test payment, communications' templates,
 * pricing's test cases and the others, Follow-ups). An item without a check fails with
 * {@value MarketPackView#NOT_AVAILABLE_YET}, so no market goes live before its check exists (fail
 * closed).
 * <p>
 * It runs in the market's scope, inside the transaction of the Market Pack read, the go-live
 * request or the go-live approval, which holds the market row: plain reads only, no lock of its
 * own, no call to an outside system (markets.yaml, LOCK ORDER). A check whose source cannot answer
 * reports {@code check_unavailable}, never an empty list.
 */
public interface MarketPackCheck {

	/** The AUTOMATIC items it evaluates; no other check may evaluate them. */
	Set<MarketPackItem> items();

	/** Why the item fails in the market; empty when it passes. */
	List<MarketPackView.Failure> evaluate(MarketPackItem item, UUID marketId);

}
