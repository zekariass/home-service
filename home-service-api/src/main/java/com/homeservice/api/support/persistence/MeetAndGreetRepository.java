package com.homeservice.api.support.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Meet-and-greets, scoped to the current market. */
public interface MeetAndGreetRepository extends JpaRepository<MeetAndGreetEntity, UUID> {

	Optional<MeetAndGreetEntity> findByScheduledByAndIdempotencyKey(UUID scheduledBy, String idempotencyKey);

	/** The meet-and-greets of these providers with a household in a category, in these statuses. */
	@Query("""
			select m from MeetAndGreetEntity m
			where m.customerId = :customerId and m.categoryCode = :categoryCode and m.providerId in :providerIds
			    and m.status in :statuses""")
	List<MeetAndGreetEntity> findForHousehold(@Param("customerId") UUID customerId,
			@Param("categoryCode") String categoryCode, @Param("providerIds") Collection<UUID> providerIds,
			@Param("statuses") Collection<String> statuses);

	/** Meet-and-greets, newest {@code scheduledStart} first, with optional filters. */
	@Query("""
			select m from MeetAndGreetEntity m
			where (:providerId is null or m.providerId = :providerId)
			    and (:customerId is null or m.customerId = :customerId)
			    and (:anyStatus = true or m.status in :statuses)
			order by m.scheduledStart desc, m.id desc""")
	List<MeetAndGreetEntity> findPage(@Param("providerId") @Nullable UUID providerId, @Param("customerId") @Nullable UUID customerId,
			@Param("anyStatus") boolean anyStatus, @Param("statuses") Collection<String> statuses, Pageable page);

	/** Meet-and-greets in these statuses (the safeguarding queue). */
	List<MeetAndGreetEntity> findByStatusIn(Collection<String> statuses);

}
