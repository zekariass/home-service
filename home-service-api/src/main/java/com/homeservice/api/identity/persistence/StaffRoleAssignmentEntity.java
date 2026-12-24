package com.homeservice.api.identity.persistence;

import java.util.Objects;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A role granted to a staff user in one market. Market-scoped, so a permission check, which reads
 * these rows in the current market, can never see another market's grants (Design §9.2:
 * permissions are limited to a market).
 */
@Entity
@Table(name = "staff_role_assignments")
public class StaffRoleAssignmentEntity extends MarketScopedEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "staff_user_id", nullable = false, updatable = false)
	private @Nullable StaffUserEntity staffUser;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "role_id", nullable = false, updatable = false)
	private @Nullable StaffRoleEntity role;

	/** For JPA. */
	protected StaffRoleAssignmentEntity() {
	}

	/** Grants the role in the current market. */
	public StaffRoleAssignmentEntity(StaffUserEntity staffUser, StaffRoleEntity role) {
		this.staffUser = Objects.requireNonNull(staffUser, "staffUser");
		this.role = Objects.requireNonNull(role, "role");
	}

	public StaffUserEntity getStaffUser() {
		return Objects.requireNonNull(staffUser, "staffUser");
	}

	public StaffRoleEntity getRole() {
		return Objects.requireNonNull(role, "role");
	}

}
