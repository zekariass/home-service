package com.homeservice.api.identity.persistence;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;

/** OTP guards of the current market. */
public interface OtpGuardRepository extends JpaRepository<OtpGuardEntity, UUID> {

	/**
	 * Creates the phone's guard unless it exists. A native upsert, so two first requests for the
	 * same phone at the same time cannot fail on the unique constraint. Native SQL is not
	 * market-scoped, so the market is a parameter: pass {@code MarketScope.require()}.
	 */
	@Modifying
	@NativeQuery("""
			insert into otp_guards (id, market_id, phone_number, failed_attempts, version, created_at, updated_at)
			values (:id, :marketId, :phoneNumber, 0, 0, :now, :now)
			on conflict (market_id, phone_number) do nothing""")
	int insertIfAbsent(UUID id, UUID marketId, String phoneNumber, Instant now);

	/** The phone's guard, locked until the transaction ends: verifications of one phone run one at a time. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select g from OtpGuardEntity g where g.phoneNumber = :phoneNumber")
	Optional<OtpGuardEntity> findWithLockByPhoneNumber(String phoneNumber);

}
