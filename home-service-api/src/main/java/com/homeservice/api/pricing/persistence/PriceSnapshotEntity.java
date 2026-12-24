package com.homeservice.api.pricing.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A stored price snapshot (Design §10.6, §15.5). Market-scoped and immutable: written once with
 * its lines, never updated or deleted (Hibernate treats it as read-only, and the database refuses
 * any change). It records the price book version and content hash, the form version, the
 * dimensions and the conditions it was calculated from, so it can be calculated again.
 */
@Entity
@Immutable
@Table(name = "price_snapshots")
public class PriceSnapshotEntity extends MarketScopedEntity {

	@Column(name = "service_code", nullable = false, length = 60)
	private String serviceCode;

	@Column(name = "variant_code", nullable = false, length = 60)
	private String variantCode;

	@Column(name = "price_book_version_id", nullable = false)
	private UUID priceBookVersionId;

	@Column(name = "price_book_key", nullable = false)
	private String priceBookKey;

	@Column(name = "price_book_number", nullable = false)
	private int priceBookNumber;

	@Column(name = "price_book_hash", nullable = false)
	private String priceBookHash;

	@Column(name = "form_version_id", nullable = false)
	private UUID formVersionId;

	@Column(name = "form_key", nullable = false)
	private String formKey;

	@Column(name = "form_number", nullable = false)
	private int formNumber;

	/** The pricing dimensions, as canonical JSON. */
	@Column(name = "dimensions", nullable = false)
	private String dimensions;

	/** The conditions, as their names in order, joined by commas; empty for none. */
	@Column(name = "conditions", nullable = false, length = 200)
	private String conditions;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "total_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "total_currency", nullable = false, length = 3))
	private Money total;

	@Column(name = "rounding_increment", nullable = false, precision = 19, scale = 4)
	private BigDecimal roundingIncrement;

	@Column(name = "rounding_mode", nullable = false, length = 20)
	private String roundingMode;

	@Column(name = "line_rounding_mode", nullable = false, length = 20)
	private String lineRoundingMode;

	@Column(name = "priced_at", nullable = false)
	private Instant pricedAt;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "price_snapshot_lines", joinColumns = @JoinColumn(name = "snapshot_id"))
	@OrderColumn(name = "line_index")
	private List<PriceSnapshotLine> lines = new ArrayList<>();

	/** For JPA. */
	protected PriceSnapshotEntity() {
		this.serviceCode = "";
		this.variantCode = "";
		this.priceBookVersionId = new UUID(0, 0);
		this.priceBookKey = "";
		this.priceBookHash = "";
		this.formVersionId = new UUID(0, 0);
		this.formKey = "";
		this.dimensions = "{}";
		this.conditions = "";
		this.total = Money.zero("XXX");
		this.roundingIncrement = BigDecimal.ONE;
		this.roundingMode = "";
		this.lineRoundingMode = "";
		this.pricedAt = Instant.EPOCH;
	}

	/**
	 * A snapshot. The total must be aligned to the currency's exponent: the caller rounds first.
	 */
	public PriceSnapshotEntity(String serviceCode, String variantCode, UUID priceBookVersionId, String priceBookKey,
			int priceBookNumber, String priceBookHash, UUID formVersionId, String formKey, int formNumber,
			String dimensions, String conditions, Money total, BigDecimal roundingIncrement, String roundingMode,
			String lineRoundingMode, Instant pricedAt, List<PriceSnapshotLine> lines, CurrencyDefinition currency) {
		this.serviceCode = Objects.requireNonNull(serviceCode, "serviceCode");
		this.variantCode = Objects.requireNonNull(variantCode, "variantCode");
		this.priceBookVersionId = Objects.requireNonNull(priceBookVersionId, "priceBookVersionId");
		this.priceBookKey = Objects.requireNonNull(priceBookKey, "priceBookKey");
		this.priceBookNumber = priceBookNumber;
		this.priceBookHash = Objects.requireNonNull(priceBookHash, "priceBookHash");
		this.formVersionId = Objects.requireNonNull(formVersionId, "formVersionId");
		this.formKey = Objects.requireNonNull(formKey, "formKey");
		this.formNumber = formNumber;
		this.dimensions = Objects.requireNonNull(dimensions, "dimensions");
		this.conditions = Objects.requireNonNull(conditions, "conditions");
		this.total = total.requireAligned(currency);
		this.roundingIncrement = Objects.requireNonNull(roundingIncrement, "roundingIncrement");
		this.roundingMode = Objects.requireNonNull(roundingMode, "roundingMode");
		this.lineRoundingMode = Objects.requireNonNull(lineRoundingMode, "lineRoundingMode");
		this.pricedAt = Objects.requireNonNull(pricedAt, "pricedAt");
		this.lines = new ArrayList<>(lines);
	}

	public String getServiceCode() {
		return serviceCode;
	}

	public String getVariantCode() {
		return variantCode;
	}

	public UUID getPriceBookVersionId() {
		return priceBookVersionId;
	}

	public String getPriceBookKey() {
		return priceBookKey;
	}

	public int getPriceBookNumber() {
		return priceBookNumber;
	}

	public String getPriceBookHash() {
		return priceBookHash;
	}

	public UUID getFormVersionId() {
		return formVersionId;
	}

	public String getFormKey() {
		return formKey;
	}

	public int getFormNumber() {
		return formNumber;
	}

	public String getDimensions() {
		return dimensions;
	}

	public String getConditions() {
		return conditions;
	}

	public Money getTotal() {
		return total;
	}

	public BigDecimal getRoundingIncrement() {
		return roundingIncrement;
	}

	public String getRoundingMode() {
		return roundingMode;
	}

	public String getLineRoundingMode() {
		return lineRoundingMode;
	}

	public Instant getPricedAt() {
		return pricedAt;
	}

	public List<PriceSnapshotLine> getLines() {
		return Collections.unmodifiableList(lines);
	}

}
