package com.homeservice.api.billing.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Credit notes of the current market (scoped by Hibernate). */
public interface CreditNoteRepository extends JpaRepository<CreditNoteEntity, UUID> {

	List<CreditNoteEntity> findByInvoiceIdOrderByNumberSequence(UUID invoiceId);

}
