package com.homeservice.api.markets.persistence;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.markets.LegalDocumentType;

/** The current market's legal documents. */
public interface LegalDocumentRepository extends JpaRepository<LegalDocumentEntity, UUID> {

	/** The highest version of the type already in effect at {@code at}, in any language. */
	@Query("""
			select max(d.documentVersion) from LegalDocumentEntity d
			where d.documentType = :documentType and d.effectiveFrom <= :at""")
	Optional<Integer> findCurrentVersion(LegalDocumentType documentType, Instant at);

	Optional<LegalDocumentEntity> findByDocumentTypeAndDocumentVersionAndLanguageCode(LegalDocumentType documentType,
			int documentVersion, String languageCode);

}
