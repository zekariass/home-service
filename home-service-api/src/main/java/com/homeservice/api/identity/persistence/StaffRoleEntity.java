package com.homeservice.api.identity.persistence;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.persistence.BaseEntity;

/**
 * A staff role and the permissions it grants (Design §9.2). Platform-wide: a role means the same in
 * every market, and is assigned per market by {@link StaffRoleAssignmentEntity}.
 */
@Entity
@Table(name = "staff_roles")
public class StaffRoleEntity extends BaseEntity {

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "staff_role_permissions", joinColumns = @JoinColumn(name = "role_id"))
	@Column(name = "permission", nullable = false)
	private Set<String> permissions = new TreeSet<>();

	/** For JPA. */
	protected StaffRoleEntity() {
		this.code = "";
		this.name = "";
	}

	public StaffRoleEntity(String code, String name) {
		this.code = Objects.requireNonNull(code, "code");
		this.name = Objects.requireNonNull(name, "name");
	}

	public void grant(Permission permission) {
		permissions.add(permission.code());
	}

	public void revoke(Permission permission) {
		permissions.remove(permission.code());
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public Set<String> getPermissions() {
		return Collections.unmodifiableSet(permissions);
	}

}
