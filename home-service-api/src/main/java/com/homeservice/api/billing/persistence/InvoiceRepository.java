package com.homeservice.api.billing.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceStatus;

/** Invoices of the current market (scoped by Hibernate). */
public interface InvoiceRepository extends JpaRepository<InvoiceEntity, UUID> {

	List<InvoiceEntity> findByAgreementIdOrderByCreatedAtAscIdAsc(UUID agreementId);

	Optional<InvoiceEntity> findByBillingScheduleIdAndPeriodNumber(UUID billingScheduleId, int periodNumber);

	/** The invoices, locked until the transaction ends, in ID order (so two callers never deadlock). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from InvoiceEntity i where i.id in :ids order by i.id")
	List<InvoiceEntity> lockAll(Collection<UUID> ids);

	/**
	 * The agreements of the payer's invoices that have a payment allocated (paid or partly paid). Only
	 * the gateway and the system allocate payments, so each is a confirmed gateway payment.
	 */
	@Query("select distinct i.agreementId from InvoiceEntity i where i.payerCustomerId = :payer and i.paid.amount > 0")
	List<UUID> findAgreementIdsWithPaymentsByPayer(UUID payer);

	/**
	 * The first local date of the agreement's earliest period after its first (period 0) in
	 * {@code status}, for example the earliest later cycle still overdue; {@code null} if none is.
	 */
	@Query("select min(i.periodStartsOn) from InvoiceEntity i where i.agreementId = :agreementId "
			+ "and i.kind = :kind and i.status = :status and i.periodNumber > 0")
	@Nullable LocalDate findEarliestLaterPeriodStart(UUID agreementId, InvoiceKind kind, InvoiceStatus status);

	/** The invoice, locked until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from InvoiceEntity i where i.id = :id")
	Optional<InvoiceEntity> lockById(UUID id);

}
