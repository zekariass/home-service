package com.homeservice.api.provider.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Availability exceptions of the current market. */
public interface AvailabilityExceptionRepository extends JpaRepository<AvailabilityExceptionEntity, UUID> {

	/** The provider's exceptions from {@code from} on, by date. */
	List<AvailabilityExceptionEntity> findByProviderIdAndDateGreaterThanEqualOrderByDateAsc(UUID providerId,
			LocalDate from);

	List<AvailabilityExceptionEntity> findByProviderIdAndDateBetweenOrderByDateAsc(UUID providerId, LocalDate from,
			LocalDate to);

	boolean existsByProviderIdAndDate(UUID providerId, LocalDate date);

}
