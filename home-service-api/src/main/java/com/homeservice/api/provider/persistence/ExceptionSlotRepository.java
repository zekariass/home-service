package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Slots of CHANGED_HOURS exceptions in the current market. */
public interface ExceptionSlotRepository extends JpaRepository<ExceptionSlotEntity, UUID> {

	List<ExceptionSlotEntity> findByExceptionIdInOrderByStartTimeAsc(Collection<UUID> exceptionIds);

	@Modifying(flushAutomatically = true, clearAutomatically = false)
	@Query("delete from ExceptionSlotEntity s where s.exceptionId = :exceptionId")
	int deleteByException(@Param("exceptionId") UUID exceptionId);

}
