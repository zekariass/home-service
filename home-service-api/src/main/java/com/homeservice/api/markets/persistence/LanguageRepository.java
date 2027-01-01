package com.homeservice.api.markets.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

/** Languages of the platform reference data. */
public interface LanguageRepository extends JpaRepository<LanguageEntity, String> {

	List<LanguageEntity> findAllByOrderByCode();

}
