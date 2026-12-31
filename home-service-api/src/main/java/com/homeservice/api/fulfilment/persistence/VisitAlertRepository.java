package com.homeservice.api.fulfilment.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.fulfilment.VisitAlertKind;
import com.homeservice.api.fulfilment.VisitAlertStatus;

/** Visit alerts of the current market. */
public interface VisitAlertRepository extends JpaRepository<VisitAlertEntity, UUID> {

	/** A visit's alerts, newest first. */
	List<VisitAlertEntity> findByVisitIdOrderByRaisedAtDescIdDesc(UUID visitId);

	/** The visit's unresolved alert of this kind, if any (at most one, by a unique index). */
	Optional<VisitAlertEntity> findByVisitIdAndKindAndStatusNot(UUID visitId, VisitAlertKind kind,
			VisitAlertStatus status);

	/** A visit's unresolved alerts. */
	List<VisitAlertEntity> findByVisitIdAndStatusNot(UUID visitId, VisitAlertStatus status);

	/** An alert, locked (PESSIMISTIC_WRITE) and read again under the lock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from VisitAlertEntity a where a.id = :id")
	Optional<VisitAlertEntity> lockById(@Param("id") UUID id);

}
