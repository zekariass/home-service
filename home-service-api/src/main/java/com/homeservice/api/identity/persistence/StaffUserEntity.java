package com.homeservice.api.identity.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.BaseEntity;

/**
 * A staff user, identified by their subject at the staff identity provider (open decision D5).
 * Platform-wide, not market-scoped: staff identity is separate from customer and provider identity
 * (Design §15.10), and one person can hold roles in several markets.
 */
@Entity
@Table(name = "staff_users")
public class StaffUserEntity extends BaseEntity {

	public enum Status {
		ACTIVE, DISABLED
	}

	@Column(name = "identity_provider", nullable = false, updatable = false)
	private String identityProvider;

	@Column(name = "external_subject", nullable = false, updatable = false)
	private String externalSubject;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	/** For JPA. */
	protected StaffUserEntity() {
		this.identityProvider = "";
		this.externalSubject = "";
		this.status = Status.ACTIVE;
	}

	public StaffUserEntity(String identityProvider, String externalSubject) {
		this.identityProvider = Objects.requireNonNull(identityProvider, "identityProvider");
		this.externalSubject = Objects.requireNonNull(externalSubject, "externalSubject");
		this.status = Status.ACTIVE;
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	public void disable() {
		status = Status.DISABLED;
	}

	public String getIdentityProvider() {
		return identityProvider;
	}

	public String getExternalSubject() {
		return externalSubject;
	}

	@Override
	public String toString() {
		return "StaffUser[id=" + getId() + ", status=" + status + "]";
	}

}
