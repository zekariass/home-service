package com.homeservice.api.identity.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Staff users. Platform-wide. */
public interface StaffUserRepository extends JpaRepository<StaffUserEntity, UUID> {

	Optional<StaffUserEntity> findByIdentityProviderAndExternalSubject(String identityProvider, String externalSubject);

}
