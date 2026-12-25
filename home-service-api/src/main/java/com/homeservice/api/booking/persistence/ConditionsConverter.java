package com.homeservice.api.booking.persistence;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.homeservice.api.pricing.PriceCondition;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Price conditions as a comma-separated list in declaration order. */
@Converter
class ConditionsConverter implements AttributeConverter<Set<PriceCondition>, String> {

	@Override
	public String convertToDatabaseColumn(Set<PriceCondition> conditions) {
		return conditions.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
	}

	@Override
	public Set<PriceCondition> convertToEntityAttribute(String column) {
		if (column.isEmpty()) {
			return Set.of();
		}
		Set<PriceCondition> conditions = EnumSet.noneOf(PriceCondition.class);
		Arrays.stream(column.split(",")).map(PriceCondition::valueOf).forEach(conditions::add);
		return Set.copyOf(conditions);
	}

}
