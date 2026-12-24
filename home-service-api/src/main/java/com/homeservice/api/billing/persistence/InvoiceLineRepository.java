package com.homeservice.api.billing.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Invoice lines of the current market (scoped by Hibernate). */
public interface InvoiceLineRepository extends JpaRepository<InvoiceLineEntity, UUID> {

	List<InvoiceLineEntity> findByInvoiceIdOrderByLineNumber(UUID invoiceId);

	List<InvoiceLineEntity> findByInvoiceIdInOrderByInvoiceIdAscLineNumberAsc(Collection<UUID> invoiceIds);

}
