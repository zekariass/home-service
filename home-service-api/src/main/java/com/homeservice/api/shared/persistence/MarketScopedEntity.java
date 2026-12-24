package com.homeservice.api.shared.persistence;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;

import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.market.MarketScope;

/**
 * The base of every business entity: {@link BaseEntity}'s columns plus {@code market_id uuid}, the
 * market the row belongs to (Design §15.9).
 * <p>
 * {@code market_id} is Hibernate's {@link TenantId}, with the {@link MarketScope current market}
 * as the tenant. So, through JPA and Hibernate (repositories, JPQL, criteria, {@code find}):
 * <ul>
 * <li>every query is restricted to the current market, including loads by ID;</li>
 * <li>an insert gets the current market automatically, and is rejected with
 * {@link com.homeservice.api.shared.market.MarketScopeRequiredException} when there is none;</li>
 * <li>{@code market_id} never changes after insert.</li>
 * </ul>
 * Native SQL, jOOQ and JDBC are not scoped: filter on {@code market_id = MarketScope.require()}
 * explicitly there.
 */
@MappedSuperclass
public abstract class MarketScopedEntity extends BaseEntity {

	@TenantId
	@Column(name = "market_id", nullable = false, updatable = false)
	private @Nullable UUID marketId;

	/** The market the row belongs to, or {@code null} before the entity is first saved. */
	public @Nullable UUID getMarketId() {
		return marketId;
	}

	/**
	 * Stamps the current market before insert, or rejects the insert when there is none. Hibernate
	 * then checks that it matches the session's market.
	 */
	@PrePersist
	void assignCurrentMarket() {
		marketId = MarketScope.require();
	}

}
