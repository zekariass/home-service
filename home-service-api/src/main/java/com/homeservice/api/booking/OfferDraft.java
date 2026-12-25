package com.homeservice.api.booking;

import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * The operator's choices for an offer version (contract OfferDraftInput); the backend works out the
 * rest: the price, scope, policies and time zone.
 *
 * @param answerChanges corrections of the request's answers, or {@code null} to keep them
 * @param conditions the price conditions the operator asserts; PUBLIC_HOLIDAY is also set by the
 * backend from the market's holidays
 */
public record OfferDraft(String variantCode, AgreementKind agreementKind, ScheduleRule schedule,
		@Nullable AnswersChange answerChanges, Set<PriceCondition> conditions,
		ProviderArrangement providerArrangement, @Nullable String messageToCustomer) {

	public OfferDraft {
		Objects.requireNonNull(variantCode, "variantCode");
		Objects.requireNonNull(agreementKind, "agreementKind");
		Objects.requireNonNull(schedule, "schedule");
		conditions = Set.copyOf(conditions);
		Objects.requireNonNull(providerArrangement, "providerArrangement");
	}

}
