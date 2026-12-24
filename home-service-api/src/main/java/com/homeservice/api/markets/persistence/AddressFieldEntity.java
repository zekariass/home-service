package com.homeservice.api.markets.persistence;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.AddressInputType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** One field of a market's address schema (Design §13.2). Market-scoped. */
@Entity
@Table(name = "address_fields")
public class AddressFieldEntity extends MarketScopedEntity {

	/** Stable key, for example {@code sub_city}. */
	@Column(name = "field_key", nullable = false, length = 40, updatable = false)
	private String fieldKey;

	@Enumerated(EnumType.STRING)
	@Column(name = "input_type", nullable = false, length = 20)
	private @Nullable AddressInputType inputType;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "required", nullable = false)
	private boolean required;

	/** Maximum length of a {@code TEXT} field; {@code null} for the other input types. */
	@Column(name = "max_length")
	private @Nullable Integer maxLength;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "address_field_labels", joinColumns = @JoinColumn(name = "address_field_id"))
	private Set<TranslatedName> labels = new LinkedHashSet<>();

	/** For JPA. */
	protected AddressFieldEntity() {
		this.fieldKey = "";
	}

	public AddressFieldEntity(String fieldKey, AddressInputType inputType, int sortOrder, boolean required,
			@Nullable Integer maxLength) {
		if ((inputType == AddressInputType.TEXT) != (maxLength != null)) {
			throw new IllegalArgumentException("A TEXT field needs a maximum length, and only a TEXT field has one");
		}
		this.fieldKey = Objects.requireNonNull(fieldKey, "fieldKey");
		this.inputType = inputType;
		this.sortOrder = sortOrder;
		this.required = required;
		this.maxLength = maxLength;
	}

	public String getFieldKey() {
		return fieldKey;
	}

	public AddressInputType getInputType() {
		return Objects.requireNonNull(inputType, "inputType");
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public boolean isRequired() {
		return required;
	}

	public @Nullable Integer getMaxLength() {
		return maxLength;
	}

	/** Labels by language, in no particular order. */
	public Set<TranslatedName> getLabels() {
		return Collections.unmodifiableSet(labels);
	}

	/** Sets the label in a language, replacing any earlier one. */
	public void putLabel(TranslatedName label) {
		labels.removeIf(existing -> existing.getLanguageCode().equals(label.getLanguageCode()));
		labels.add(label);
	}

}
