package com.homeservice.api.support.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** SOS alerts, scoped to the current market. */
public interface SosAlertRepository extends JpaRepository<SosAlertEntity, UUID> {

	/** The account's alert that is not RESOLVED, if any (at most one: a partial unique index). */
	@Query("select a from SosAlertEntity a where a.providerAccountId = :accountId and a.status <> 'RESOLVED'")
	Optional<SosAlertEntity> findUnresolved(@Param("accountId") UUID accountId);

	/**
	 * Alerts in these statuses, as the live board lists them: the unresolved ones first, escalated
	 * ones first among them, then oldest first; RESOLVED ones after them, newest first.
	 */
	@Query("""
			select a from SosAlertEntity a where a.status in :statuses
			order by case when a.status = 'RESOLVED' then 1 else 0 end asc,
			    case when a.status <> 'RESOLVED' and a.escalated = true then 0 else 1 end asc,
			    case when a.status <> 'RESOLVED' then a.raisedAt end asc,
			    case when a.status = 'RESOLVED' then a.raisedAt end desc,
			    a.id asc""")
	List<SosAlertEntity> findBoard(@Param("statuses") Collection<String> statuses, Pageable page);

}
