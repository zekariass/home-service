package com.homeservice.api.ledger;

import java.util.Objects;

import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * The outcome of a successful earning transition.
 *
 * @param earning the earning in its new state
 * @param transition the transition applied, as decided by {@link EarningTransitions#TABLE}
 * @param posting the ledger transaction that moved the earning's money
 */
public record EarningTransitionOutcome(EarningView earning, TransitionResult<EarningStatus, EarningEvent> transition,
		LedgerTransactionView posting) {

	public EarningTransitionOutcome {
		Objects.requireNonNull(earning, "earning");
		Objects.requireNonNull(transition, "transition");
		Objects.requireNonNull(posting, "posting");
	}

	/**
	 * For logs and messages: the earning's ID and status, the transition and the posting's ID, never
	 * the provider's ID or amounts (personal financial data must not reach logs).
	 */
	@Override
	public String toString() {
		return "EarningTransitionOutcome[earning=" + this.earning + ", transition=" + this.transition.from() + " --"
				+ this.transition.event() + "--> " + this.transition.to() + ", posting=" + this.posting.id() + "]";
	}

}
