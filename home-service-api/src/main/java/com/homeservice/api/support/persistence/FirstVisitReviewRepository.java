package com.homeservice.api.support.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** First-visit reviews, scoped to the current market. */
public interface FirstVisitReviewRepository extends JpaRepository<FirstVisitReviewEntity, UUID> {

	Optional<FirstVisitReviewEntity> findByAssignmentId(UUID assignmentId);

	/**
	 * How many reviews of the provider with the household in the category, not CANCELLED, are of
	 * visits starting at or before {@code startsAt} (Q7(c): counted by visit order).
	 */
	@Query("""
			select count(r) from FirstVisitReviewEntity r
			where r.providerId = :providerId and r.customerId = :customerId and r.categoryCode = :categoryCode
			    and r.status <> 'CANCELLED' and r.visitStartsAt <= :startsAt""")
	long countReviewedUpTo(@Param("providerId") UUID providerId, @Param("customerId") UUID customerId,
			@Param("categoryCode") String categoryCode, @Param("startsAt") Instant startsAt);

	/**
	 * The providers among {@code providerIds} with a review of the household in the category still
	 * PENDING at {@code now} at or past its {@code blocksFrom} (Q7: more than the block hours overdue).
	 */
	@Query("""
			select distinct r.providerId from FirstVisitReviewEntity r
			where r.customerId = :customerId and r.categoryCode = :categoryCode and r.providerId in :providerIds
			    and r.status = 'PENDING' and r.blocksFrom <= :now""")
	List<UUID> findBlockedProviders(@Param("customerId") UUID customerId, @Param("categoryCode") String categoryCode,
			@Param("providerIds") Collection<UUID> providerIds, @Param("now") Instant now);

	/**
	 * The providers among {@code providerIds} held back by a CONCERNS finding (Q8): the latest finding
	 * is CONCERNS and the officer has not approved it (AWAITING_APPROVAL, PENDING after a RETURN, or
	 * ESCALATED).
	 */
	@Query("""
			select distinct r.providerId from FirstVisitReviewEntity r
			where r.providerId in :providerIds and r.result = 'CONCERNS'
			    and r.status in ('AWAITING_APPROVAL', 'PENDING', 'ESCALATED')""")
	List<UUID> findProvidersWithOpenConcerns(@Param("providerIds") Collection<UUID> providerIds);

	/** Reviews, soonest {@code dueBy} first, with optional filters; {@code overdueOnly} keeps only PENDING ones due before {@code now}. */
	@Query("""
			select r from FirstVisitReviewEntity r
			where (:providerId is null or r.providerId = :providerId)
			    and (:customerId is null or r.customerId = :customerId)
			    and (:anyStatus = true or r.status in :statuses)
			    and (:overdueOnly = false or (r.status = 'PENDING' and r.dueBy < :now))
			order by r.dueBy asc, r.id asc""")
	List<FirstVisitReviewEntity> findPage(@Param("providerId") @Nullable UUID providerId,
			@Param("customerId") @Nullable UUID customerId, @Param("anyStatus") boolean anyStatus,
			@Param("statuses") Collection<String> statuses, @Param("overdueOnly") boolean overdueOnly,
			@Param("now") Instant now,
			Pageable page);

	/** Reviews in these statuses (the safeguarding queue). */
	List<FirstVisitReviewEntity> findByStatusIn(Collection<String> statuses);

}
