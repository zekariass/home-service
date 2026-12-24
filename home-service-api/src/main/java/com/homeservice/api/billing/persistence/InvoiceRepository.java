package com.homeservice.api.billing.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Invoices of the current market (scoped by Hibernate). */
public interface InvoiceRepository extends JpaRepository<InvoiceEntity, UUID> {

	List<InvoiceEntity> findByAgreementIdOrderByCreatedAtAscIdAsc(UUID agreementId);

	Optional<InvoiceEntity> findByBillingScheduleIdAndPeriodNumber(UUID billingScheduleId, int periodNumber);

	/** The invoices, locked until the transaction ends, in ID order (so two callers never deadlock). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from InvoiceEntity i where i.id in :ids order by i.id")
	List<InvoiceEntity> lockAll(Collection<UUID> ids);

	/** The invoice, locked until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from InvoiceEntity i where i.id = :id")
	Optional<InvoiceEntity> lockById(UUID id);

}
