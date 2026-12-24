package com.homeservice.api.catalogue.persistence;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A variant of a service, for example deep cleaning (Design §5.1). Market-scoped. */
@Entity
@Table(name = "service_variants")
public class VariantEntity extends MarketScopedEntity {

	@Column(name = "service_id", nullable = false, updatable = false)
	private @Nullable UUID serviceId;

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "service_variant_texts", joinColumns = @JoinColumn(name = "service_variant_id"))
	private Set<TranslatedText> texts = new LinkedHashSet<>();

	/** For JPA. */
	protected VariantEntity() {
		this.code = "";
	}

	public VariantEntity(UUID serviceId, String code, int sortOrder, Set<TranslatedText> texts) {
		this.serviceId = Objects.requireNonNull(serviceId, "serviceId");
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.active = true;
		this.texts = new LinkedHashSet<>(texts);
	}

	public UUID getServiceId() {
		return Objects.requireNonNull(serviceId, "serviceId");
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

	public Set<TranslatedText> getTexts() {
		return Collections.unmodifiableSet(texts);
	}

}
