package com.homeservice.api.fulfilment.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.fulfilment.NoAccessReportStatus;

/** No-access reports of the current market. */
public interface NoAccessReportRepository extends JpaRepository<NoAccessReportEntity, UUID> {

	/** A visit's reports, newest first. */
	List<NoAccessReportEntity> findByVisitIdOrderByReportedAtDescIdDesc(UUID visitId);

	/** The visit's report in this status; at most one PENDING (a unique index). */
	Optional<NoAccessReportEntity> findFirstByVisitIdAndStatusOrderByReportedAtDesc(UUID visitId,
			NoAccessReportStatus status);

}
