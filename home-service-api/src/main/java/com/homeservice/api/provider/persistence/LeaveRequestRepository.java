package com.homeservice.api.provider.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.provider.LeaveRequestStatus;

/** Leave requests of the current market. */
public interface LeaveRequestRepository extends JpaRepository<LeaveRequestEntity, UUID> {

	List<LeaveRequestEntity> findByProviderIdAndStatusIn(UUID providerId, Collection<LeaveRequestStatus> statuses);

	/** The provider's leave in one of the statuses that shares a day with {@code from} to {@code to}. */
	@Query("""
			select l from LeaveRequestEntity l
			where l.providerId = :providerId and l.status in :statuses
			and l.startsOn <= :to and l.endsOn >= :from
			order by l.startsOn, l.id""")
	List<LeaveRequestEntity> findOverlapping(@Param("providerId") UUID providerId,
			@Param("statuses") Collection<LeaveRequestStatus> statuses, @Param("from") LocalDate from,
			@Param("to") LocalDate to);

	List<LeaveRequestEntity> findByIdIn(Collection<UUID> ids);

}
