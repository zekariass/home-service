package com.homeservice.api.promotions.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.promotions.InvoiceDiscountStatus;

/** The market's invoice discounts (every query is scoped to the current market). */
public interface InvoiceDiscountRepository extends JpaRepository<InvoiceDiscountEntity, UUID> {

	/**
	 * Locks the discount row. Only for a transaction that has not read it yet: on an instance already
	 * in the persistence context with an older version, Hibernate throws an optimistic-lock failure.
	 * The module locks with {@code PromotionRecords.lockFresh} instead (LOCK ORDER step 5).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select d from InvoiceDiscountEntity d where d.id = :id")
	Optional<InvoiceDiscountEntity> findForUpdate(UUID id);

	/** The invoice's discounts, oldest first. */
	List<InvoiceDiscountEntity> findByInvoiceIdOrderByIdAsc(UUID invoiceId);

	/** The invoice's discounts in these statuses, oldest first. */
	List<InvoiceDiscountEntity> findByInvoiceIdAndStatusInOrderByIdAsc(UUID invoiceId,
			Collection<InvoiceDiscountStatus> statuses);

	/** IDs of the invoice's discounts in this status, in ID order (no lock). */
	@Query("select d.id from InvoiceDiscountEntity d where d.invoiceId = :invoiceId and d.status = :status order by d.id")
	List<UUID> findIdsByInvoiceIdAndStatus(UUID invoiceId, InvoiceDiscountStatus status);

	/** A page of a promotion's discounts, newest first, after {@code before}. */
	@Query("""
			select d from InvoiceDiscountEntity d
			where d.promotionId = :promotionId and (:before is null or d.id < :before)
			order by d.id desc
			""")
	List<InvoiceDiscountEntity> findPageByPromotion(UUID promotionId, @Nullable UUID before, Pageable page);

}
