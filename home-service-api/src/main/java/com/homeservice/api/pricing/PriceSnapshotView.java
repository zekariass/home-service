package com.homeservice.api.pricing;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.PricingDimensions;

/**
 * A stored, immutable price snapshot (Design §10.6, §15.5): the price with its lines, and
 * everything needed to calculate it again from its stored versions. An offer, order or payment
 * keeps its ID (P0.26 and later); later catalogue or price changes never alter it.
 *
 * @param id the snapshot's ID
 * @param quote the price as calculated and stored
 * @param formVersion the form version the answers were given to
 * @param formVersionId that version's ID
 * @param dimensions the pricing dimensions the answers gave that the price book declares: all the
 * price was calculated from (a dimension the book does not read is not kept)
 * @param conditions the conditions that held
 * @param pricedAt the time the price book version in effect was chosen for
 */
public record PriceSnapshotView(UUID id, PriceQuote quote, ConfigVersionRef formVersion, UUID formVersionId,
		PricingDimensions dimensions, Set<PriceCondition> conditions, Instant pricedAt) {

	public PriceSnapshotView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(quote, "quote");
		Objects.requireNonNull(formVersion, "formVersion");
		Objects.requireNonNull(formVersionId, "formVersionId");
		Objects.requireNonNull(dimensions, "dimensions");
		conditions = conditions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(conditions));
		Objects.requireNonNull(pricedAt, "pricedAt");
	}

	/** What the price was calculated from. */
	public PriceInput input() {
		return new PriceInput(quote.variantCode(), dimensions, conditions);
	}

	/** Without amounts or dimension values, which describe a customer's order and home. */
	@Override
	public String toString() {
		return "PriceSnapshotView[id=" + id + ", quote=" + quote + ", formVersion=" + formVersion + "]";
	}

}
