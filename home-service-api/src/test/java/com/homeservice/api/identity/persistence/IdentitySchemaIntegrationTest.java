package com.homeservice.api.identity.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.IdentityTestData;

/**
 * The schema keeps a child row in its parent's market: a session, refresh token or step-up
 * challenge that names a row of another market is refused by the database, whatever the code does.
 */
@IntegrationTest
class IdentitySchemaIntegrationTest {

	static final Timestamp NOW = Timestamp.from(Instant.parse("2026-12-24T17:00:00Z"));

	static final Timestamp LATER = Timestamp.from(Instant.parse("2026-12-25T17:00:00Z"));

	@Autowired
	ApplicationContext context;

	@Autowired
	JdbcTemplate jdbc;

	IdentityTestData data;

	UUID ethiopia;

	UUID uganda;

	@BeforeEach
	void setUp() {
		data = IdentityTestData.from(context);
		data.reset();
		ethiopia = data.market("ET");
		uganda = data.market("UG");
	}

	@AfterEach
	void tearDown() {
		data.reset();
	}

	@Test
	void aSessionIsInItsAccountsMarket() {
		UUID account = account(ethiopia);

		session(ethiopia, account);
		assertThatExceptionOfType(DataIntegrityViolationException.class).isThrownBy(() -> session(uganda, account));
	}

	@Test
	void aRefreshTokenIsInItsSessionsMarket() {
		UUID session = session(ethiopia, account(ethiopia));

		refreshToken(ethiopia, session);
		assertThatExceptionOfType(DataIntegrityViolationException.class).isThrownBy(() -> refreshToken(uganda, session));
	}

	@Test
	void aStepUpChallengeIsInItsAccountsMarket() {
		UUID account = account(ethiopia);

		stepUpChallenge(ethiopia, account);
		assertThatExceptionOfType(DataIntegrityViolationException.class)
			.isThrownBy(() -> stepUpChallenge(uganda, account));
		assertThat(jdbc.queryForObject("select count(*) from otp_challenges", Integer.class)).isEqualTo(1);
	}

	private UUID account(UUID market) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into user_accounts (id, market_id, account_type, phone_number, status, version, created_at, updated_at)
				values (?, ?, 'CUSTOMER', '+251900000155', 'ACTIVE', 0, ?, ?)""", id, market, NOW, NOW);
		return id;
	}

	private UUID session(UUID market, UUID account) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				insert into user_sessions (id, market_id, account_id, device_id, status, authenticated_at, expires_at,
				    version, created_at, updated_at)
				values (?, ?, ?, 'test-device-0001', 'ACTIVE', ?, ?, 0, ?, ?)""", id, market, account, NOW, LATER, NOW, NOW);
		return id;
	}

	private void refreshToken(UUID market, UUID session) {
		jdbc.update("""
				insert into refresh_tokens (id, market_id, session_id, token_hash, status, expires_at, version, created_at,
				    updated_at)
				values (?, ?, ?, ?, 'ACTIVE', ?, 0, ?, ?)""", UUID.randomUUID(), market, session,
				"0".repeat(63) + (market.equals(ethiopia) ? "1" : "2"), LATER, NOW, NOW);
	}

	private void stepUpChallenge(UUID market, UUID account) {
		jdbc.update("""
				insert into otp_challenges (id, market_id, phone_number, purpose, account_type, account_id, code_nonce,
				    code_hash, code_length, status, failed_attempts, expires_at, version, created_at, updated_at)
				values (?, ?, '+251900000155', 'STEP_UP', 'CUSTOMER', ?, ?, ?, 6, 'PENDING', 0, ?, 0, ?, ?)""",
				UUID.randomUUID(), market, account, UUID.randomUUID(), "a".repeat(64), LATER, NOW, NOW);
	}

}
