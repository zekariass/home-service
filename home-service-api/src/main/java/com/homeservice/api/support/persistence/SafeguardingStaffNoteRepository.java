package com.homeservice.api.support.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SafeguardingStaffNoteRepository extends JpaRepository<SafeguardingStaffNoteEntity, UUID> {

	List<SafeguardingStaffNoteEntity> findByRecordTypeAndRecordIdOrderByWrittenAtAscIdAsc(String recordType,
			UUID recordId);

}
