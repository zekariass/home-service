package com.homeservice.api.catalogue.persistence;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A service category, for example cleaning (Design §3.1). Market-scoped. */
@Entity
@Table(name = "service_categories")
public class CategoryEntity extends MarketScopedEntity {

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "illustrative", nullable = false)
	private boolean illustrative;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "service_category_texts", joinColumns = @JoinColumn(name = "service_category_id"))
	private Set<TranslatedText> texts = new LinkedHashSet<>();

	/** For JPA. */
	protected CategoryEntity() {
		this.code = "";
	}

	public CategoryEntity(String code, int sortOrder, boolean illustrative, Set<TranslatedText> texts) {
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.illustrative = illustrative;
		this.active = true;
		this.texts = new LinkedHashSet<>(texts);
	}

	public String getCode() {
		return code;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

	public boolean isActive() {
		return active;
	}

	public void activate() {
		this.active = true;
	}

	public void deactivate() {
		this.active = false;
	}

	public Set<TranslatedText> getTexts() {
		return Collections.unmodifiableSet(texts);
	}

}
