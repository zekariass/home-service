package com.homeservice.api.identity;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.identity.config.OwnerAccountProperties;
import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.shared.access.StaffAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Identity's implementation of the shared {@link StaffAccess} port, for the markets module.
 * <p>
 * The owner account is the active staff user whose identity provider and subject are the ones the
 * deployment configuration names ({@link OwnerAccountProperties}); with no configuration there is
 * none. It is compared on every call, so a changed configuration or a disabled staff user takes
 * effect at once.
 */
@Service
class IdentityStaffAccess implements StaffAccess {

	/** Permissions are read across the markets of this cell, so this query names no market. */
	private static final String MARKETS_WHERE_HELD = """
			select distinct a.market_id from staff_role_assignments a
			join staff_users u on u.id = a.staff_user_id
			join staff_role_permissions p on p.role_id = a.role_id
			where a.staff_user_id = :staffUserId and u.status = 'ACTIVE' and p.permission = :permission""";

	private final MarketPermissions permissions;

	private final StepUpVerification stepUp;

	private final StaffUserRepository staffUsers;

	private final OwnerAccountProperties owner;

	private final JdbcClient jdbc;

	IdentityStaffAccess(MarketPermissions permissions, StepUpVerification stepUp, StaffUserRepository staffUsers,
			OwnerAccountProperties owner, JdbcClient jdbc) {
		this.permissions = permissions;
		this.stepUp = stepUp;
		this.staffUsers = staffUsers;
		this.owner = owner;
		this.jdbc = jdbc;
	}

	@Override
	public UUID requireStaffUser() {
		return CurrentUser.requireStaff().id();
	}

	@Override
	public boolean holds(String permission) {
		return this.permissions.has(Permission.of(permission));
	}

	@Override
	@Transactional(readOnly = true)
	public Set<UUID> marketsWhereHeld(String permission) {
		Permission checked = Permission.of(permission);
		return CurrentUser.find()
			.filter(AuthenticatedUser::isStaff)
			.map(user -> this.jdbc.sql(MARKETS_WHERE_HELD)
				.param("staffUserId", user.id())
				.param("permission", checked.code())
				.query(UUID.class)
				.list())
			.map(list -> (Set<UUID>) list.stream().collect(Collectors.toUnmodifiableSet()))
			.orElse(Set.of());
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isOwnerAccount() {
		if (!this.owner.configured()) {
			return false;
		}
		return CurrentUser.find()
			.filter(AuthenticatedUser::isStaff)
			.flatMap(user -> this.staffUsers.findById(user.id()))
			.filter(StaffUserEntity::isActive)
			.filter(user -> user.getIdentityProvider().equals(this.owner.identityProvider())
					&& user.getExternalSubject().equals(this.owner.subject()))
			.isPresent();
	}

	/**
	 * Identity's step-up check (a sign-in no older than its maximum age), plus a second factor in the
	 * sign-in's authentication methods.
	 */
	@Override
	public void requireRecentMultiFactorSignIn() {
		this.stepUp.require();
		List<String> methods = CurrentUser.require().authenticationMethods();
		if (!methods.contains("mfa")) {
			throw new StepUpRequiredException(this.stepUp.maxAge());
		}
	}

}
