package com.homeservice.api.identity;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.identity.persistence.StaffRoleAssignmentRepository;
import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Permission checks for staff, limited to a market (Design §9.2). A staff user holds a permission
 * in a market when one of the roles assigned to them in that market grants it. The check reads the
 * role assignments in the {@link MarketScope current market}, so a grant in one market never counts
 * in another. Customers and providers hold no staff permissions.
 * <p>
 * Permissions are read from the database on every check rather than from the access token, so
 * taking a role away, or disabling a staff user, takes effect on their next request.
 */
@Service
public class MarketPermissions {

	private final StaffRoleAssignmentRepository assignments;

	MarketPermissions(StaffRoleAssignmentRepository assignments) {
		this.assignments = assignments;
	}

	/**
	 * Whether the signed-in user is an active staff user holding the permission in the current market.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	@Transactional(readOnly = true)
	public boolean has(Permission permission) {
		MarketScope.require();
		return CurrentUser.find()
			.filter(AuthenticatedUser::isStaff)
			.map(user -> assignments.holds(user.id(), permission.code()))
			.orElse(false);
	}

	/**
	 * Whether another staff user, named by ID, is active and holds the permission in the current
	 * market: for example whether a follow-up task may be given to them. False for an unknown ID.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	@Transactional(readOnly = true)
	public boolean staffUserHas(UUID staffUserId, Permission permission) {
		MarketScope.require();
		return this.assignments.holds(staffUserId, permission.code());
	}

	/** Whether the signed-in user is an active staff user holding some role in the current market. */
	@Transactional(readOnly = true)
	public boolean holdsAnyRole() {
		MarketScope.require();
		return CurrentUser.find()
			.filter(AuthenticatedUser::isStaff)
			.map(user -> assignments.holdsAnyRole(user.id()))
			.orElse(false);
	}

	/**
	 * Whether at least one active staff user holds every one of these permissions in the current
	 * market (through one role or several), whoever is signed in. For checks such as the Market Pack's
	 * SOS_RESPONDERS_ASSIGNED (support.yaml, NOBODY TO ANSWER).
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	@Transactional(readOnly = true)
	public boolean anyStaffHoldsAll(Permission... permissions) {
		MarketScope.require();
		Set<String> codes = Arrays.stream(permissions).map(Permission::code).collect(Collectors.toUnmodifiableSet());
		if (codes.isEmpty()) {
			throw new IllegalArgumentException("At least one permission");
		}
		return !assignments.findHoldingAll(codes, codes.size(), StaffUserEntity.Status.ACTIVE).isEmpty();
	}

	/**
	 * Requires the permission in the current market.
	 * @throws AuthenticationRequiredException (401) if no one is signed in
	 * @throws MarketPermissionDeniedException (403) if the signed-in user does not hold it
	 */
	@Transactional(readOnly = true)
	public void require(Permission permission) {
		CurrentUser.require();
		if (!has(permission)) {
			throw new MarketPermissionDeniedException(permission);
		}
	}

	/** The signed-in staff user's permissions in the current market, ordered; empty for anyone else. */
	@Transactional(readOnly = true)
	public List<Permission> currentPermissions() {
		MarketScope.require();
		return CurrentUser.find()
			.filter(AuthenticatedUser::isStaff)
			.map(user -> assignments.permissionsOf(user.id()).stream().map(Permission::of).toList())
			.orElse(List.of());
	}

}
