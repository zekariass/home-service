package com.homeservice.api.identity.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Staff roles. Platform-wide. */
public interface StaffRoleRepository extends JpaRepository<StaffRoleEntity, UUID> {

}
