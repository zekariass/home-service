package com.homeservice.api.billing.payment.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.billing.PaymentIntentStatus;

/** The invoices of payment intents in the current market (scoped by Hibernate). */
public interface PaymentIntentInvoiceRepository extends JpaRepository<PaymentIntentInvoiceEntity, UUID> {

	List<PaymentIntentInvoiceEntity> findByIntentIdOrderByInvoiceId(UUID intentId);

	/** The share that holds this invoice for an open intent, if any (at most one). */
	Optional<PaymentIntentInvoiceEntity> findByOpenInvoiceId(UUID invoiceId);

	/**
	 * How many intents other than {@code intentId} that pay this invoice are in one of the
	 * {@code paid} statuses (their payment captured, allocated or not).
	 */
	@Query("""
			select count(s) from PaymentIntentInvoiceEntity s, PaymentIntentEntity i
			where s.intentId = i.id and s.invoiceId = :invoiceId and i.id <> :intentId and i.status in :paid
			""")
	long countOtherIntentsIn(UUID invoiceId, UUID intentId, List<PaymentIntentStatus> paid);

}
