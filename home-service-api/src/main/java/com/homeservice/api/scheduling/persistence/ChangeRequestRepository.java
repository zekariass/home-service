package com.homeservice.api.scheduling.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.scheduling.agreement.ChangeRequestKind;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;

/** Change requests of the current market's agreements. */
public interface ChangeRequestRepository extends JpaRepository<ChangeRequestEntity, UUID> {

	List<ChangeRequestEntity> findByAgreementIdOrderByCreatedAtAscIdAsc(UUID agreementId);

	List<ChangeRequestEntity> findByAgreementIdAndKindAndStatus(UUID agreementId, ChangeRequestKind kind,
			ChangeRequestStatus status);

	boolean existsByOccurrenceIdAndKindAndStatus(UUID occurrenceId, ChangeRequestKind kind,
			ChangeRequestStatus status);

	boolean existsByAgreementIdAndKindAndStatusAndOccurrenceIdIsNull(UUID agreementId, ChangeRequestKind kind,
			ChangeRequestStatus status);

}
