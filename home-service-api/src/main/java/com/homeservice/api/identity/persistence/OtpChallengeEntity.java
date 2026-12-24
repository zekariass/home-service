package com.homeservice.api.identity.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.identity.AccountType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A one-time code sent to a phone. Only an HMAC of the code is stored. A challenge accepts a
 * limited number of wrong attempts, after which it is exhausted and even the right code fails.
 */
@Entity
@Table(name = "otp_challenges")
public class OtpChallengeEntity extends MarketScopedEntity {

	public enum Purpose {
		SIGN_IN, STEP_UP
	}

	public enum Status {
		PENDING, VERIFIED, EXHAUSTED, SUPERSEDED
	}

	@Column(name = "phone_number", nullable = false, updatable = false)
	private String phoneNumber;

	@Enumerated(EnumType.STRING)
	@Column(name = "purpose", nullable = false, updatable = false)
	private Purpose purpose;

	@Enumerated(EnumType.STRING)
	@Column(name = "account_type", nullable = false, updatable = false)
	private AccountType accountType;

	/** The account being re-verified (step-up only). */
	@Column(name = "account_id", updatable = false)
	private @Nullable UUID accountId;

	@Column(name = "code_hash", nullable = false)
	private String codeHash;

	@Column(name = "code_length", nullable = false, updatable = false)
	private int codeLength;

	@Column(name = "language", updatable = false)
	private @Nullable String language;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "failed_attempts", nullable = false)
	private int failedAttempts;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "verified_at")
	private @Nullable Instant verifiedAt;

	/** For JPA. */
	protected OtpChallengeEntity() {
		this.phoneNumber = "";
		this.purpose = Purpose.SIGN_IN;
		this.accountType = AccountType.CUSTOMER;
		this.codeHash = "";
		this.status = Status.PENDING;
		this.expiresAt = Instant.EPOCH;
	}

	/**
	 * A pending challenge. The code hash is assigned with {@link #assignCodeHash} once the entity
	 * has its ID, because the hash covers the ID.
	 */
	public OtpChallengeEntity(String phoneNumber, Purpose purpose, AccountType accountType, @Nullable UUID accountId,
			int codeLength, @Nullable String language, Instant expiresAt) {
		this.phoneNumber = Objects.requireNonNull(phoneNumber, "phoneNumber");
		this.purpose = Objects.requireNonNull(purpose, "purpose");
		this.accountType = Objects.requireNonNull(accountType, "accountType");
		if ((purpose == Purpose.STEP_UP) != (accountId != null)) {
			throw new IllegalArgumentException("A step-up challenge, and only one, names the account it re-verifies");
		}
		this.accountId = accountId;
		this.codeLength = codeLength;
		this.language = language;
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.codeHash = "";
		this.status = Status.PENDING;
	}

	/** Sets the code's hash, once. */
	public void assignCodeHash(String codeHash) {
		if (!this.codeHash.isEmpty()) {
			throw new IllegalStateException("The code hash is already set");
		}
		this.codeHash = Objects.requireNonNull(codeHash, "codeHash");
	}

	/** Whether a code may still be checked against this challenge at {@code now}. */
	public boolean isOpen(Instant now) {
		return status == Status.PENDING && now.isBefore(expiresAt);
	}

	/** Counts a wrong code; the challenge is exhausted once {@code maxAttempts} are used. */
	public void recordFailedAttempt(int maxAttempts) {
		requirePending();
		failedAttempts++;
		if (failedAttempts >= maxAttempts) {
			status = Status.EXHAUSTED;
		}
	}

	public void markVerified(Instant now) {
		requirePending();
		status = Status.VERIFIED;
		verifiedAt = now;
	}

	/** A newer code was sent to the same phone; this one no longer works. */
	public void supersede() {
		requirePending();
		status = Status.SUPERSEDED;
	}

	private void requirePending() {
		if (status != Status.PENDING) {
			throw new IllegalStateException("The challenge is " + status);
		}
	}

	public String getPhoneNumber() {
		return phoneNumber;
	}

	public Purpose getPurpose() {
		return purpose;
	}

	public AccountType getAccountType() {
		return accountType;
	}

	public Optional<UUID> getAccountId() {
		return Optional.ofNullable(accountId);
	}

	public String getCodeHash() {
		return codeHash;
	}

	public int getCodeLength() {
		return codeLength;
	}

	public @Nullable String getLanguage() {
		return language;
	}

	public Status getStatus() {
		return status;
	}

	public int getFailedAttempts() {
		return failedAttempts;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	@Override
	public String toString() {
		return "OtpChallenge[id=" + getId() + ", purpose=" + purpose + ", status=" + status + ", failedAttempts="
				+ failedAttempts + "]";
	}

}
