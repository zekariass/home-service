package com.homeservice.api.pricing.persistence;

import java.math.BigDecimal;
import java.util.Objects;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * One line of a price snapshot, a row of {@code price_snapshot_lines}. Element of
 * {@link PriceSnapshotEntity#getLines()}: no market of its own, written once with its snapshot
 * and never changed (the database refuses it).
 */
@Embeddable
public class PriceSnapshotLine {

	@Column(name = "rule_code", nullable = false, length = 60)
	private String ruleCode;

	@Column(name = "rule_type", nullable = false, length = 20)
	private String ruleType;

	/** The line's labels by language tag, as canonical JSON. */
	@Column(name = "labels", nullable = false)
	private String labels;

	@Column(name = "quantity")
	private @Nullable Long quantity;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "unit_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "unit_currency", length = 3))
	private @Nullable Money unitAmount;

	@Column(name = "percent", precision = 9, scale = 4)
	private @Nullable BigDecimal percent;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "line_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "line_currency", nullable = false, length = 3))
	private Money amount;

	@Column(name = "informational", nullable = false)
	private boolean informational;

	/** For JPA. */
	protected PriceSnapshotLine() {
		this.ruleCode = "";
		this.ruleType = "";
		this.labels = "{}";
		this.amount = Money.zero("XXX");
	}

	/**
	 * A line. Its amounts must be aligned to the currency's exponent: the caller rounds first.
	 */
	public PriceSnapshotLine(String ruleCode, String ruleType, String labels, @Nullable Long quantity,
			@Nullable Money unitAmount, @Nullable BigDecimal percent, Money amount, boolean informational,
			CurrencyDefinition currency) {
		this.ruleCode = Objects.requireNonNull(ruleCode, "ruleCode");
		this.ruleType = Objects.requireNonNull(ruleType, "ruleType");
		this.labels = Objects.requireNonNull(labels, "labels");
		this.quantity = quantity;
		this.unitAmount = (unitAmount == null) ? null : unitAmount.requireAligned(currency);
		this.percent = percent;
		this.amount = amount.requireAligned(currency);
		this.informational = informational;
	}

	public String getRuleCode() {
		return ruleCode;
	}

	public String getRuleType() {
		return ruleType;
	}

	public String getLabels() {
		return labels;
	}

	public @Nullable Long getQuantity() {
		return quantity;
	}

	public @Nullable Money getUnitAmount() {
		return unitAmount;
	}

	public @Nullable BigDecimal getPercent() {
		return percent;
	}

	public Money getAmount() {
		return amount;
	}

	public boolean isInformational() {
		return informational;
	}

}
