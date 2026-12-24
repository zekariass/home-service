package com.homeservice.api.markets;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.CurrencyRepository;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/** Currency definitions from the {@code currencies} table, for {@code Money}. */
@Component
class DatabaseCurrencyDefinitions implements CurrencyDefinitions {

	private final CurrencyRepository currencies;

	DatabaseCurrencyDefinitions(CurrencyRepository currencies) {
		this.currencies = currencies;
	}

	@Override
	public Optional<CurrencyDefinition> find(String code) {
		return currencies.findById(code).map(CurrencyEntity::toDefinition);
	}

}
