package com.homeservice.api.billing.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** The current market's number series (scoped by Hibernate). */
public interface NumberSeriesRepository extends JpaRepository<NumberSeriesEntity, UUID> {

	/**
	 * The series of one document type, locked ({@code SELECT ... FOR UPDATE}) until the
	 * transaction ends: a concurrent issue of the same type waits here, and then reads the series
	 * as the first one left it.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from NumberSeriesEntity s where s.series = :series")
	Optional<NumberSeriesEntity> lockSeries(DocumentSeries series);

	Optional<NumberSeriesEntity> findBySeries(DocumentSeries series);

}
