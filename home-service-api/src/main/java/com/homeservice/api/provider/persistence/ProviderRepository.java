package com.homeservice.api.provider.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Provider records of the current market. */
public interface ProviderRepository extends JpaRepository<ProviderEntity, UUID> {

	boolean existsByReference(String reference);

	/** The records linked to an identity account, newest first. */
	List<ProviderEntity> findByAccountIdOrderByIdDesc(UUID accountId);

	/** The record, locked for the transaction ({@code SELECT ... FOR UPDATE}). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from ProviderEntity p where p.id = :id")
	Optional<ProviderEntity> findLockedById(@Param("id") UUID id);

	/** Whether another open record (not closed or offboarded) has the phone number. */
	@Query("""
			select count(p) > 0 from ProviderEntity p
			where p.phoneNumber = :phoneNumber and p.id <> :exceptId
			and p.status not in (com.homeservice.api.provider.ProviderStatus.APPLICATION_CLOSED,
			com.homeservice.api.provider.ProviderStatus.OFFBOARDED)""")
	boolean existsOpenWithPhoneNumber(@Param("phoneNumber") String phoneNumber, @Param("exceptId") UUID exceptId);

}
