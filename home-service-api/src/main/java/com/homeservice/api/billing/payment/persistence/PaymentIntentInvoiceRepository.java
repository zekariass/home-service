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

	/** The shares of every intent that pays this invoice, open or not. */
	List<PaymentIntentInvoiceEntity> findByInvoiceId(UUID invoiceId);

	/**
	 * Only the IDs of the intents that pay this invoice, open or not, in ID order: read before those
	 * intents are locked, so no copy of them is held while waiting for the locks.
	 */
	@Query("select distinct s.intentId from PaymentIntentInvoiceEntity s where s.invoiceId = :invoiceId "
			+ "order by s.intentId")
	List<UUID> findIntentIdsByInvoiceId(UUID invoiceId);

	/** How many invoices the intent pays. */
	long countByIntentId(UUID intentId);

	/** The share that holds this invoice for an open intent, if any (at most one). */
	Optional<PaymentIntentInvoiceEntity> findByOpenInvoiceId(UUID invoiceId);

	/**
	 * Only the ID of the intent that holds this invoice's open slot, if any: read before that intent
	 * is locked, so no copy of its shares is held while waiting for the lock.
	 */
	@Query("select s.intentId from PaymentIntentInvoiceEntity s where s.openInvoiceId = :invoiceId")
	Optional<UUID> findOpenIntentIdByInvoiceId(UUID invoiceId);

	/** How many intents that pay this invoice are in one of the {@code statuses}. */
	@Query("""
			select count(s) from PaymentIntentInvoiceEntity s, PaymentIntentEntity i
			where s.intentId = i.id and s.invoiceId = :invoiceId and i.status in :statuses
			""")
	long countIntentsIn(UUID invoiceId, List<PaymentIntentStatus> statuses);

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
