package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.homeservice.api.training.CertificationAwardStatus;

public interface CertificationAwardRepository extends JpaRepository<CertificationAwardEntity, UUID> {

	/** The provider's awards, newest first. */
	List<CertificationAwardEntity> findByProviderIdOrderByAwardedAtDescIdDesc(UUID providerId);

	/** The provider's awards for the skill, newest first. */
	List<CertificationAwardEntity> findByProviderIdAndSkillCodeOrderByAwardedAtDescIdDesc(UUID providerId,
			String skillCode);

	/** The market's awards of the skill in the status, in ID order. */
	List<CertificationAwardEntity> findBySkillCodeAndStatusOrderByIdAsc(String skillCode,
			CertificationAwardStatus status);

	/** The provider of an award, read without loading the award (so a later locked read is fresh). */
	@Query("select a.providerId from CertificationAwardEntity a where a.id = :id")
	Optional<UUID> findProviderIdById(@Param("id") UUID id);

	/** The award, locked for the transaction. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from CertificationAwardEntity a where a.id = :id")
	Optional<CertificationAwardEntity> findForUpdate(@Param("id") UUID id);

	/**
	 * A page of the market's awards, newest first, after the cursor ({@code afterAt} and
	 * {@code afterId}, both null for the first page).
	 */
	@Query("""
			select a from CertificationAwardEntity a
			where (:providerId is null or a.providerId = :providerId)
			  and (:skillCode is null or a.skillCode = :skillCode)
			  and (:levelCode is null or a.levelCode = :levelCode)
			  and a.status in :statuses
			  and (cast(:afterAt as Instant) is null or a.awardedAt < :afterAt
			       or (a.awardedAt = :afterAt and a.id < :afterId))
			order by a.awardedAt desc, a.id desc
			""")
	List<CertificationAwardEntity> findPage(@Param("providerId") @Nullable UUID providerId,
			@Param("skillCode") @Nullable String skillCode, @Param("levelCode") @Nullable String levelCode,
			@Param("statuses") Collection<CertificationAwardStatus> statuses, @Param("afterAt") @Nullable Instant afterAt,
			@Param("afterId") @Nullable UUID afterId, Pageable page);

}
