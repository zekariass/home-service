package com.homeservice.api.scheduling.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Schedule versions of the current market's agreements. */
public interface ScheduleRepository extends JpaRepository<ScheduleEntity, UUID> {

	/** Every version of an agreement's schedule, proposed ones included, by number. */
	List<ScheduleEntity> findByAgreementIdOrderByNumber(UUID agreementId);

}
