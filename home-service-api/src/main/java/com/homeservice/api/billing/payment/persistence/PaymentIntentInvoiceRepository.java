package com.homeservice.api.billing.payment.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** The invoices of payment intents in the current market (scoped by Hibernate). */
public interface PaymentIntentInvoiceRepository extends JpaRepository<PaymentIntentInvoiceEntity, UUID> {

	List<PaymentIntentInvoiceEntity> findByIntentIdOrderByInvoiceId(UUID intentId);

}
