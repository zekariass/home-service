package com.homeservice.api.ledger;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * An earning as staff see it (ledger.yaml AdminEarning): the earning, its open holds and its
 * latest reversal request.
 */
public record EarningDetailView(EarningView earning, List<EarningHoldView> holds, @Nullable EarningReversalView reversal) {

	public EarningDetailView {
		Objects.requireNonNull(earning, "earning");
		holds = List.copyOf(holds);
	}

}
