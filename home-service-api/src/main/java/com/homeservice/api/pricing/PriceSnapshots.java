package com.homeservice.api.pricing;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.pricing.persistence.PriceSnapshotEntity;
import com.homeservice.api.pricing.persistence.PriceSnapshotLine;
import com.homeservice.api.shared.money.CurrencyDefinition;

/** Maps price snapshots between their published views and their entities. Package-private. */
final class PriceSnapshots {

	/** The form versions' config type, whose refs a snapshot stores. */
	static final String FORM_TYPE = "catalogue.form";

	private PriceSnapshots() {
	}

	/**
	 * The entity for a price.
	 * @param dimensions the dimensions to keep: those of the answers that the price book declares
	 */
	static PriceSnapshotEntity entity(PriceQuote quote, UUID priceBookVersionId, AnsweredForm form,
			PricingDimensions dimensions, Instant pricedAt, Set<PriceCondition> conditions, CurrencyDefinition currency) {
		List<PriceSnapshotLine> lines = quote.lines()
			.stream()
			.map(line -> new PriceSnapshotLine(line.rule(), line.type().name(),
					PriceDimensionsJson.writeLabels(line.labels()), line.quantity(), line.unitAmount(), line.percent(),
					line.amount(), line.informational(), currency))
			.toList();
		ConfigVersionRef priceBook = quote.priceBook().ref();
		return new PriceSnapshotEntity(quote.serviceCode(), quote.variantCode(), priceBookVersionId, priceBook.key(),
				priceBook.number(), quote.priceBook().contentHash(), form.formVersionId(), form.formVersion().key(),
				form.formVersion().number(), PriceDimensionsJson.write(dimensions), writeConditions(conditions),
				quote.total(), quote.rounding().increment(), quote.rounding().mode().name(),
				quote.rounding().lineMode().name(), pricedAt, lines, currency);
	}

	static PriceSnapshotView view(PriceSnapshotEntity entity, CurrencyDefinition currency) {
		List<PriceLine> lines = entity.getLines()
			.stream()
			.map(line -> new PriceLine(line.getRuleCode(), PriceRuleType.valueOf(line.getRuleType()),
					PriceDimensionsJson.readLabels(line.getLabels()), line.getQuantity(),
					(line.getUnitAmount() == null) ? null : line.getUnitAmount().toCurrencyPrecision(currency),
					line.getPercent(), line.getAmount().toCurrencyPrecision(currency), line.isInformational()))
			.toList();
		PriceBookVersion priceBook = new PriceBookVersion(
				new ConfigVersionRef(PricingConfigTypes.PRICE_BOOK, entity.getPriceBookKey(), entity.getPriceBookNumber()),
				entity.getPriceBookHash());
		PriceRounding rounding = new PriceRounding(entity.getRoundingIncrement(),
				RoundingMode.valueOf(entity.getRoundingMode()), RoundingMode.valueOf(entity.getLineRoundingMode()));
		PriceQuote quote = new PriceQuote(priceBook, entity.getServiceCode(), entity.getVariantCode(), lines,
				entity.getTotal().toCurrencyPrecision(currency), rounding);
		return new PriceSnapshotView(requireId(entity), quote,
				new ConfigVersionRef(FORM_TYPE, entity.getFormKey(), entity.getFormNumber()), entity.getFormVersionId(),
				PriceDimensionsJson.read(entity.getDimensions()), readConditions(entity.getConditions()),
				entity.getPricedAt());
	}

	static String writeConditions(Set<PriceCondition> conditions) {
		return EnumSet.copyOf(conditions.isEmpty() ? EnumSet.noneOf(PriceCondition.class) : conditions)
			.stream()
			.map(Enum::name)
			.collect(Collectors.joining(","));
	}

	static Set<PriceCondition> readConditions(String conditions) {
		if (conditions.isEmpty()) {
			return Set.of();
		}
		return Arrays.stream(conditions.split(",")).map(PriceCondition::valueOf).collect(Collectors.toSet());
	}

	private static UUID requireId(PriceSnapshotEntity entity) {
		UUID id = entity.getId();
		if (id == null) {
			throw new IllegalStateException("A stored snapshot has an ID");
		}
		return id;
	}

}
