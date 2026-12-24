package com.homeservice.api.identity.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.homeservice.api.identity.AccountType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A customer's or provider's sign-in identity: a verified phone number in one market. Profiles
 * belong to the customer and provider modules, which refer to the account by its ID.
 */
@Entity
@Table(name = "user_accounts")
public class UserAccountEntity extends MarketScopedEntity {

	public enum Status {
		ACTIVE, DISABLED
	}

	@Enumerated(EnumType.STRING)
	@Column(name = "account_type", nullable = false, updatable = false)
	private AccountType accountType;

	/** E.164. Personal data: never log it. */
	@Column(name = "phone_number", nullable = false)
	private String phoneNumber;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	/** For JPA. */
	protected UserAccountEntity() {
		this.accountType = AccountType.CUSTOMER;
		this.phoneNumber = "";
		this.status = Status.ACTIVE;
	}

	/** A new, active account for a phone number that has just been verified. */
	public UserAccountEntity(AccountType accountType, String phoneNumber) {
		this.accountType = Objects.requireNonNull(accountType, "accountType");
		this.phoneNumber = Objects.requireNonNull(phoneNumber, "phoneNumber");
		this.status = Status.ACTIVE;
	}

	public AccountType getAccountType() {
		return accountType;
	}

	public String getPhoneNumber() {
		return phoneNumber;
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	public void disable() {
		this.status = Status.DISABLED;
	}

	@Override
	public String toString() {
		return "UserAccount[id=" + getId() + ", type=" + accountType + ", status=" + status + "]";
	}

}
