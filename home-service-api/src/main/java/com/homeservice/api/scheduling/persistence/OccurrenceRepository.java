package com.homeservice.api.scheduling.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/** Occurrences of the current market's agreements. */
public interface OccurrenceRepository extends JpaRepository<OccurrenceEntity, UUID> {

	List<OccurrenceEntity> findByAgreementIdOrderByStartsAtAscIdAsc(UUID agreementId);

	/** An agreement's occurrences starting at or after {@code from}, earliest first. */
	List<OccurrenceEntity> findByAgreementIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(UUID agreementId,
			Instant from);

	/** An agreement's occurrences in the given statuses starting at or after {@code from}. */
	List<OccurrenceEntity> findByAgreementIdAndStatusInAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(
			UUID agreementId, Collection<OccurrenceStatus> statuses, Instant from);

	/** An agreement's occurrences in the given statuses, earliest first. */
	List<OccurrenceEntity> findByAgreementIdAndStatusInOrderByStartsAtAscIdAsc(UUID agreementId,
			Collection<OccurrenceStatus> statuses);

}
