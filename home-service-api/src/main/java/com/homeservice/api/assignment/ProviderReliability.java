package com.homeservice.api.assignment;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.assignment.persistence.AssignmentQueries;

/**
 * A provider's reliability record (assignment.yaml PROVIDER WITHDRAWAL; decided by the owner on
 * 2026-12-31, register C0-C Q13): the number of their late withdrawals, nothing more. Each one is
 * an assignment flagged {@code lateWithdrawal} and a {@link ProviderWithdrewLate} event.
 * <p>
 * OPEN-QUESTION (P1.C1b-2c; https://github.com/zekariass/home-service/pull/50): whether the count
 * expires or leads to anything (a review, a lower rank) is not settled. Placeholder: a plain count
 * of all time, with no consequence.
 * <p>
 * Works in the caller's {@link com.homeservice.api.shared.market.MarketScope}: the count is the
 * market's.
 */
@Service
public class ProviderReliability {

	private final AssignmentQueries assignments;

	ProviderReliability(AssignmentQueries assignments) {
		this.assignments = assignments;
	}

	/**
	 * The provider's late withdrawals in the current market.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public long lateWithdrawals(UUID providerId) {
		return this.assignments.countLateWithdrawals(providerId);
	}

}
