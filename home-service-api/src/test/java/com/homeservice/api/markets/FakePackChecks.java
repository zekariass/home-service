package com.homeservice.api.markets;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Test-only: the Market Pack checks other modules will register (billing, communications, pricing
 * and the others), passing only for the markets a test adds to {@link #PASSING}. For every other
 * market, Ethiopia and Uganda included, they answer as the application does without them: FAILED,
 * {@value MarketPackView#NOT_AVAILABLE_YET}. Items whose real check exists ({@link #REAL_CHECKS}) are
 * left to it.
 */
@Component
class FakePackChecks implements MarketPackCheck {

	static final Set<UUID> PASSING = ConcurrentHashMap.newKeySet();

	/** The AUTOMATIC items another module's real check evaluates (support's SOS responders). */
	static final Set<MarketPackItem> REAL_CHECKS = Set.of(MarketPackItem.SOS_RESPONDERS_ASSIGNED);

	@Override
	public Set<MarketPackItem> items() {
		Set<MarketPackItem> items = EnumSet.noneOf(MarketPackItem.class);
		for (MarketPackItem item : MarketPackItem.values()) {
			if (item.kind() == MarketPackItem.Kind.AUTOMATIC && !MarketPackEvaluator.OWN_CHECKS.contains(item)
					&& !REAL_CHECKS.contains(item)) {
				items.add(item);
			}
		}
		return items;
	}

	@Override
	public List<MarketPackView.Failure> evaluate(MarketPackItem item, UUID marketId) {
		return PASSING.contains(marketId) ? List.of() : List.of(MarketPackView.Failure.of(MarketPackView.NOT_AVAILABLE_YET));
	}

}
