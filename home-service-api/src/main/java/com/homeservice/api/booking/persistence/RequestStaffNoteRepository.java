package com.homeservice.api.booking.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Staff notes of the current market's requests (scoped by Hibernate). */
public interface RequestStaffNoteRepository extends JpaRepository<RequestStaffNoteEntity, UUID> {

	/** A request's notes, oldest first. */
	List<RequestStaffNoteEntity> findByRequestIdOrderByCreatedAtAscIdAsc(UUID requestId);

}
