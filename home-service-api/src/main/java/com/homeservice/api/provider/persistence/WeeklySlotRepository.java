package com.homeservice.api.provider.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Weekly pattern slots of the current market. */
public interface WeeklySlotRepository extends JpaRepository<WeeklySlotEntity, UUID> {

	List<WeeklySlotEntity> findByProviderIdOrderByWeekdayAscStartTimeAsc(UUID providerId);

	/** Removes the provider's whole weekly pattern (scoped to the current market, like every JPQL statement). */
	@Modifying(flushAutomatically = true, clearAutomatically = false)
	@Query("delete from WeeklySlotEntity s where s.providerId = :providerId")
	int deleteByProvider(@Param("providerId") UUID providerId);

}
