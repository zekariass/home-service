package com.homeservice.api.support.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The market's safeguarding configuration (scoped to the current market, like every JPA query). */
public interface SafeguardingConfigurationRepository extends JpaRepository<SafeguardingSettingsEntity, UUID> {

	@Query("select s from SafeguardingSettingsEntity s")
	Optional<SafeguardingSettingsEntity> findSettings();

	@Query("select s from SafeguardingRequirementSetEntity s order by s.riskTierCode, s.serviceCode")
	List<SafeguardingRequirementSetEntity> findSets();

	@Query("select i from SafeguardingRequirementItemEntity i order by i.setId, i.sortOrder, i.code")
	List<SafeguardingRequirementItemEntity> findItems();

}
