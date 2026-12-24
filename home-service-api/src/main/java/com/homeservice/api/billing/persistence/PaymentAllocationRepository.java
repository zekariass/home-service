package com.homeservice.api.billing.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Payment allocations of the current market (scoped by Hibernate). */
public interface PaymentAllocationRepository extends JpaRepository<PaymentAllocationEntity, UUID> {

	List<PaymentAllocationEntity> findByPaymentIdOrderByInvoiceId(UUID paymentId);

	List<PaymentAllocationEntity> findByInvoiceIdOrderByAllocatedAtAscIdAsc(UUID invoiceId);

}
