package com.homeservice.api.shared.persistence;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * Test-only market-scoped entity with a {@link Money} attribute and a reference code, mapped and
 * guarded the way business entities do it (table in {@code db/test-migration}).
 */
@Entity
@Table(name = "test_priced_items")
public class PricedTestItem extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, length = 16)
	private String reference;

	@Column(name = "label", nullable = false)
	private String label;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "price_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "price_currency", nullable = false, length = 3))
	private Money price;

	protected PricedTestItem() {
		this.reference = "";
		this.label = "";
		this.price = Money.zero("ETB");
	}

	/**
	 * Money enters an entity only aligned to its currency's exponent, which the column cannot
	 * check: the caller rounds first, and the entity refuses anything finer.
	 */
	public PricedTestItem(String reference, String label, Money price, CurrencyDefinition currency) {
		this.reference = reference;
		this.label = label;
		this.price = price.requireAligned(currency);
	}

	/** Test-only: skips the alignment check, to prove the column's own guard. */
	static PricedTestItem withUncheckedPrice(String reference, Money price) {
		PricedTestItem item = new PricedTestItem();
		item.reference = reference;
		item.label = "Unchecked fixture";
		item.price = price;
		return item;
	}

	public String getReference() {
		return reference;
	}

	public String getLabel() {
		return label;
	}

	public Money getPrice() {
		return price;
	}

	public void reprice(Money price, CurrencyDefinition currency) {
		this.price = price.requireAligned(currency);
	}

}
