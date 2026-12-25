package com.homeservice.api.booking.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

import com.homeservice.api.booking.RequestStatus;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

/** Requests of the current market (scoped by Hibernate). */
public interface RequestRepository extends JpaRepository<RequestEntity, UUID> {

	boolean existsByReference(String reference);

	/**
	 * The request, locked until the transaction ends. Every change of a request or of its offer
	 * locks the request first, then the offer, so two changes of one request run one after the
	 * other and never deadlock.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from RequestEntity r where r.id = :id")
	Optional<RequestEntity> lockById(UUID id);

	/**
	 * As {@link #lockById}, but fails at once ({@code NOWAIT}) when another transaction holds the
	 * lock, with {@link org.springframework.dao.PessimisticLockingFailureException}. For the expiry
	 * timer, whose transaction holds the timer's row while an acceptance holding the request waits
	 * to cancel that timer: waiting here would deadlock, so the timer gives way and retries.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
	@Query("select r from RequestEntity r where r.id = :id")
	Optional<RequestEntity> lockByIdWithoutWaiting(UUID id);

	/** A customer's requests, newest first. */
	@Query("select r from RequestEntity r where r.customerId = :customerId order by r.createdAt desc, r.id desc")
	List<RequestEntity> findOwnedBy(UUID customerId, Pageable page);

	/**
	 * The staff queue: by SLA due time, soonest first and those without one last, then oldest first.
	 */
	@Query("""
			select r from RequestEntity r
			where r.status in :statuses
			  and (:serviceCode is null or r.serviceCode = :serviceCode)
			  and (:reference is null or r.reference = :reference)
			  and (:customerId is null or r.customerId = :customerId)
			order by r.slaDueAt asc nulls last, r.createdAt asc, r.id asc
			""")
	List<RequestEntity> findQueue(Collection<RequestStatus> statuses, @Nullable String serviceCode,
			@Nullable String reference, @Nullable UUID customerId, Pageable page);

}
