package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MarketRepository extends JpaRepository<MarketEntity, UUID> {

	/** Active markets with their currency and languages, in one query. */
	@EntityGraph(attributePaths = { "defaultCurrency", "languages" })
	List<MarketEntity> findByActiveTrueOrderByCode();

	@EntityGraph(attributePaths = { "defaultCurrency", "languages" })
	Optional<MarketEntity> findByCodeAndActiveTrue(String code);

	/** The ID of the active market with this code. */
	@Query("select m.id from MarketEntity m where m.code = :code and m.active = true")
	Optional<UUID> findActiveIdByCode(String code);

	/** The ID of the market with this code, active or not. */
	@Query("select m.id from MarketEntity m where m.code = :code")
	Optional<UUID> findIdByCode(String code);

}
