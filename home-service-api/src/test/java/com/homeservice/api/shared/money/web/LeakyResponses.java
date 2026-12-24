package com.homeservice.api.shared.money.web;

import java.util.List;

import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/** Fixtures for {@code MoneyBoundaryTests}: web types that break, and one that keeps, the rule. */
public final class LeakyResponses {

	private LeakyResponses() {
	}

	public record PriceResponse(Money price) {
	}

	public record PriceListResponse(List<Money> prices) {
	}

	public static final class PriceView {

		public Money price() {
			return Money.zero("ETB");
		}

	}

	public record WellFormedPriceResponse(MoneyAmount price) {
	}

}
