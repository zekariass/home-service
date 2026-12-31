package com.homeservice.api.assignment;

/**
 * Why a provider withdraws from an accepted job (contract schema {@code JobWithdrawalReasonCode}).
 * Codes only, so no health or personal details are ever typed in.
 */
public enum JobWithdrawalReasonCode {
	UNABLE_TO_ATTEND, TRANSPORT, EMERGENCY, SAFETY_CONCERN, OTHER
}
