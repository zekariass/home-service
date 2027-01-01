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

	/** The market with this ID, active or not, with its currency and languages. */
	@EntityGraph(attributePaths = { "defaultCurrency", "languages" })
	Optional<MarketEntity> findWithConfigurationById(UUID id);

	/** The ID of the market with this code, active or not. */
	/** Every market of this cell, in any status, by code. */
	@EntityGraph(attributePaths = { "defaultCurrency", "languages", "defaultLanguage" })
	List<MarketEntity> findAllByOrderByCode();

	/** A market of this cell in any status. */
	@EntityGraph(attributePaths = { "defaultCurrency", "languages", "defaultLanguage" })
	Optional<MarketEntity> findByCode(String code);

	boolean existsByCode(String code);

	@Query("select m.id from MarketEntity m where m.code = :code")
	Optional<UUID> findIdByCode(String code);

}
