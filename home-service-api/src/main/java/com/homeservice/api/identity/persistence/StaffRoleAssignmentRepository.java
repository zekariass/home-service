package com.homeservice.api.identity.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Role assignments of the current market. Both queries are restricted to the current market by
 * Hibernate, and both ignore disabled staff users.
 */
public interface StaffRoleAssignmentRepository extends JpaRepository<StaffRoleAssignmentEntity, UUID> {

	@Query("""
			select count(a) from StaffRoleAssignmentEntity a join a.staffUser u join a.role r join r.permissions p
			where u.id = :staffUserId and u.status = :active and p = :permission""")
	long countGrants(UUID staffUserId, String permission, StaffUserEntity.Status active);

	@Query("""
			select distinct p from StaffRoleAssignmentEntity a join a.staffUser u join a.role r join r.permissions p
			where u.id = :staffUserId and u.status = :active order by p""")
	List<String> findPermissions(UUID staffUserId, StaffUserEntity.Status active);

	@Query("""
			select count(a) from StaffRoleAssignmentEntity a join a.staffUser u
			where u.id = :staffUserId and u.status = :active""")
	long countAssignments(UUID staffUserId, StaffUserEntity.Status active);

	/**
	 * The active staff users who hold all {@code count} of these permissions in the current market,
	 * through one role or several.
	 */
	@Query("""
			select u.id from StaffRoleAssignmentEntity a join a.staffUser u join a.role r join r.permissions p
			where u.status = :active and p in :permissions
			group by u.id having count(distinct p) = :count""")
	List<UUID> findHoldingAll(Collection<String> permissions, long count, StaffUserEntity.Status active);

	/** Whether an active staff user holds any role in the current market. */
	default boolean holdsAnyRole(UUID staffUserId) {
		return countAssignments(staffUserId, StaffUserEntity.Status.ACTIVE) > 0;
	}

	/** Whether the active staff user holds the permission in the current market. */
	default boolean holds(UUID staffUserId, String permission) {
		return countGrants(staffUserId, permission, StaffUserEntity.Status.ACTIVE) > 0;
	}

	/** The active staff user's permissions in the current market, ordered by code. */
	default List<String> permissionsOf(UUID staffUserId) {
		return findPermissions(staffUserId, StaffUserEntity.Status.ACTIVE);
	}

}
