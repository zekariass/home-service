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
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.ScopeItemKind;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * Something a service, or one of its variants, includes or excludes (Design §5.1).
 * Market-scoped.
 */
@Entity
@Table(name = "service_scope_items")
public class ScopeItemEntity extends MarketScopedEntity {

	@Column(name = "service_id", nullable = false, updatable = false)
	private @Nullable UUID serviceId;

	/** The variant it applies to, or {@code null} for every variant. */
	@Column(name = "variant_id", updatable = false)
	private @Nullable UUID variantId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false)
	private ScopeItemKind kind;

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "service_scope_item_names", joinColumns = @JoinColumn(name = "service_scope_item_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected ScopeItemEntity() {
		this.code = "";
		this.kind = ScopeItemKind.INCLUDED;
	}

	public ScopeItemEntity(UUID serviceId, @Nullable UUID variantId, ScopeItemKind kind, String code, int sortOrder,
			Set<TranslatedName> names) {
		this.serviceId = Objects.requireNonNull(serviceId, "serviceId");
		this.variantId = variantId;
		this.kind = Objects.requireNonNull(kind, "kind");
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.names = new LinkedHashSet<>(names);
	}

	public UUID getServiceId() {
		return Objects.requireNonNull(serviceId, "serviceId");
	}

	public @Nullable UUID getVariantId() {
		return variantId;
	}

	public ScopeItemKind getKind() {
		return kind;
	}

	public String getCode() {
		return code;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

}
