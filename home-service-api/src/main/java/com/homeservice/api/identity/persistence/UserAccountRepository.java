package com.homeservice.api.identity.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.homeservice.api.identity.AccountType;

/** Accounts of the current market. */
public interface UserAccountRepository extends JpaRepository<UserAccountEntity, UUID> {

	Optional<UserAccountEntity> findByAccountTypeAndPhoneNumber(AccountType accountType, String phoneNumber);

}
