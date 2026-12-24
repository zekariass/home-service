package com.homeservice.api.markets.persistence;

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

/** An identity document type a market accepts, for example Fayda (Design §13.2). Market-scoped. */
@Entity
@Table(name = "id_types")
public class IdTypeEntity extends MarketScopedEntity {

	/** Stable code, for example {@code FAYDA}. */
	@Column(name = "code", nullable = false, length = 40, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "id_type_names", joinColumns = @JoinColumn(name = "id_type_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected IdTypeEntity() {
		this.code = "";
	}

	public IdTypeEntity(String code, int sortOrder, boolean active) {
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.active = active;
	}

	public String getCode() {
		return code;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public boolean isActive() {
		return active;
	}

	/** Names by language, in no particular order. */
	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

	/** Sets the name in a language, replacing any earlier one. */
	public void putName(TranslatedName translated) {
		names.removeIf(existing -> existing.getLanguageCode().equals(translated.getLanguageCode()));
		names.add(translated);
	}

}
