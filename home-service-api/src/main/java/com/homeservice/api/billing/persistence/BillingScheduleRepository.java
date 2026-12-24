package com.homeservice.api.billing.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Billing schedules of the current market (scoped by Hibernate). */
public interface BillingScheduleRepository extends JpaRepository<BillingScheduleEntity, UUID> {

	Optional<BillingScheduleEntity> findByAgreementId(UUID agreementId);

	/** The schedule, locked until the transaction ends, so two runs never invoice one period at once. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from BillingScheduleEntity s where s.id = :id")
	Optional<BillingScheduleEntity> lockById(UUID id);

}
