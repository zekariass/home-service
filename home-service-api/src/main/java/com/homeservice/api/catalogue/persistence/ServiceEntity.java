package com.homeservice.api.catalogue.persistence;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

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

import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A service of the catalogue, for example house cleaning (Design §3, §5.1). Market-scoped. Its
 * code is also the key of its form versions, so it never changes.
 */
@Entity
@Table(name = "services")
public class ServiceEntity extends MarketScopedEntity {

	@Column(name = "category_id", nullable = false)
	private @Nullable UUID categoryId;

	@Column(name = "risk_tier_id", nullable = false)
	private @Nullable UUID riskTierId;

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "illustrative", nullable = false)
	private boolean illustrative;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "service_models", joinColumns = @JoinColumn(name = "service_id"))
	@Enumerated(EnumType.STRING)
	@Column(name = "model", nullable = false)
	private Set<ServiceModel> models = EnumSet.noneOf(ServiceModel.class);

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "service_texts", joinColumns = @JoinColumn(name = "service_id"))
	private Set<TranslatedText> texts = new LinkedHashSet<>();

	/** For JPA. */
	protected ServiceEntity() {
		this.code = "";
	}

	public ServiceEntity(UUID categoryId, UUID riskTierId, String code, int sortOrder, boolean illustrative,
			Set<ServiceModel> models, Set<TranslatedText> texts) {
		this.categoryId = Objects.requireNonNull(categoryId, "categoryId");
		this.riskTierId = Objects.requireNonNull(riskTierId, "riskTierId");
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.illustrative = illustrative;
		this.active = true;
		this.models = EnumSet.copyOf(models);
		this.texts = new LinkedHashSet<>(texts);
	}

	public UUID getCategoryId() {
		return Objects.requireNonNull(categoryId, "categoryId");
	}

	public UUID getRiskTierId() {
		return Objects.requireNonNull(riskTierId, "riskTierId");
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

	public Set<ServiceModel> getModels() {
		return Collections.unmodifiableSet(models);
	}

	public Set<TranslatedText> getTexts() {
		return Collections.unmodifiableSet(texts);
	}

}
