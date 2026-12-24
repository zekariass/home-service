package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's public holidays. */
public interface PublicHolidayRepository extends JpaRepository<PublicHolidayEntity, UUID> {

	/** Active holidays with their names and announced dates, in one query. */
	@EntityGraph(attributePaths = { "names", "announcedDates" })
	List<PublicHolidayEntity> findByActiveTrueOrderByCode();

}
