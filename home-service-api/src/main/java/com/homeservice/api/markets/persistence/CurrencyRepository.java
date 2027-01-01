package com.homeservice.api.markets.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CurrencyRepository extends JpaRepository<CurrencyEntity, String> {

	java.util.List<CurrencyEntity> findAllByOrderByCode();

}
