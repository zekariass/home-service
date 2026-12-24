package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's business hours. */
public interface BusinessHoursRepository extends JpaRepository<BusinessHoursEntity, UUID> {

	List<BusinessHoursEntity> findAllByOrderByDayOfWeekAscOpensAtAsc();

}
