package com.homeservice.api.promotions.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.promotions.PromotionKind;
import com.homeservice.api.promotions.PromotionStatus;

/** The market's promotions (every query is scoped to the current market). */
public interface PromotionRepository extends JpaRepository<PromotionEntity, UUID> {

	/** Locks the promotion row (LOCK ORDER step 4). Refresh it after the lock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from PromotionEntity p where p.id = :id")
	Optional<PromotionEntity> findForUpdate(UUID id);

	/** The promotion with this code (stored in upper case), whatever its status. */
	Optional<PromotionEntity> findByCode(String code);

	boolean existsByReference(String reference);

	/** Another ACTIVE REFERRAL promotion than {@code id}, if there is one. */
	boolean existsByKindAndStatusAndIdNot(PromotionKind kind, PromotionStatus status, UUID id);

	/** A page of the market's promotions, newest first (UUIDv7 IDs), after {@code before}. */
	@Query("""
			select p from PromotionEntity p
			where (:status is null or p.status = :status)
			  and (:kind is null or p.kind = :kind)
			  and (:before is null or p.id < :before)
			order by p.id desc
			""")
	List<PromotionEntity> findPage(@Nullable PromotionStatus status, @Nullable PromotionKind kind,
			@Nullable UUID before, Pageable page);

}
