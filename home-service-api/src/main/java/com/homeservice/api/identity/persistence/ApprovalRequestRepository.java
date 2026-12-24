package com.homeservice.api.identity.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.identity.ApprovalStatus;

/** Approval requests of the current market. */
public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequestEntity, UUID> {

	/** Locked, so two checkers deciding at once are serialised and the second sees the decision. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from ApprovalRequestEntity a where a.id = :id")
	Optional<ApprovalRequestEntity> findWithLockById(UUID id);

	List<ApprovalRequestEntity> findByStatusAndRequiredPermissionInAndMakerIdNotOrderByCreatedAt(ApprovalStatus status,
			Collection<String> requiredPermissions, UUID makerId);

}
