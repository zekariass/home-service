package com.homeservice.api.identity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

import com.homeservice.api.identity.otp.FakeOtpSender;
import com.homeservice.api.identity.persistence.StaffRoleAssignmentEntity;
import com.homeservice.api.identity.persistence.StaffRoleAssignmentRepository;
import com.homeservice.api.identity.persistence.StaffRoleEntity;
import com.homeservice.api.identity.persistence.StaffRoleRepository;
import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.identity.security.AuthenticatedUserToken;
import com.homeservice.api.identity.session.AccessTokenIssuer;
import com.homeservice.api.shared.market.MarketLookup;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Test data for the identity integration tests, which share one application context and database:
 * removes every identity row, Redis counter and fake SMS before each test, and creates staff users
 * with roles in a market. Built by each test from beans, so it changes no context.
 */
public final class IdentityTestData {

	private final JdbcTemplate jdbc;

	private final StringRedisTemplate redis;

	private final FakeOtpSender sms;

	private final StaffUserRepository staffUsers;

	private final StaffRoleRepository roles;

	private final StaffRoleAssignmentRepository assignments;

	private final AccessTokenIssuer accessTokens;

	private final MarketLookup markets;

	public IdentityTestData(JdbcTemplate jdbc, StringRedisTemplate redis, FakeOtpSender sms, StaffUserRepository staffUsers,
			StaffRoleRepository roles, StaffRoleAssignmentRepository assignments, AccessTokenIssuer accessTokens,
			MarketLookup markets) {
		this.jdbc = jdbc;
		this.redis = redis;
		this.sms = sms;
		this.staffUsers = staffUsers;
		this.roles = roles;
		this.assignments = assignments;
		this.accessTokens = accessTokens;
		this.markets = markets;
	}

	/** Built from the shared application context's beans. */
	public static IdentityTestData from(ApplicationContext context) {
		return new IdentityTestData(context.getBean(JdbcTemplate.class), context.getBean(StringRedisTemplate.class),
				context.getBean(FakeOtpSender.class), context.getBean(StaffUserRepository.class),
				context.getBean(StaffRoleRepository.class), context.getBean(StaffRoleAssignmentRepository.class),
				context.getBean(AccessTokenIssuer.class), context.getBean(MarketLookup.class));
	}

	/** Removes every identity row, rate-limit counter and fake SMS. */
	public void reset() {
		for (String table : List.of("approval_requests", "staff_role_assignments", "staff_role_permissions",
				"staff_roles", "staff_users", "refresh_tokens", "user_sessions", "otp_challenges", "otp_guards",
				"user_accounts")) {
			jdbc.update("delete from " + table);
		}
		Set<String> keys = redis.keys("identity:*");
		if (!keys.isEmpty()) {
			redis.delete(keys);
		}
		sms.clear();
		SecurityContextHolder.clearContext();
	}

	public UUID market(String code) {
		return markets.findMarketId(code).orElseThrow();
	}

	/** A staff user holding a role with these permissions in each of the markets. */
	public UUID staffUser(String subject, List<String> markets, String... permissions) {
		StaffUserEntity user = staffUsers.save(new StaffUserEntity("https://idp.example.test", subject));
		if (permissions.length > 0) {
			StaffRoleEntity role = new StaffRoleEntity("role-" + subject, "Test role for " + subject);
			for (String permission : permissions) {
				role.grant(Permission.of(permission));
			}
			StaffRoleEntity saved = roles.save(role);
			for (String code : markets) {
				MarketScope.run(market(code), () -> assignments.save(new StaffRoleAssignmentEntity(user, saved)));
			}
		}
		return Objects.requireNonNull(user.getId());
	}

	/** A staff access token, as staff sign-in would issue it after MFA. */
	public String staffToken(UUID staffUserId, Instant authenticatedAt) {
		return accessTokens.issueForStaff(staffUserId, authenticatedAt, List.of("pwd", "mfa")).value();
	}

	/** Runs code as the staff user in the market, as a request would. */
	public <T> T asStaff(UUID staffUserId, String market, Instant authenticatedAt, Supplier<T> action) {
		SecurityContextHolder.getContext().setAuthentication(new AuthenticatedUserToken(
				new AuthenticatedUser(PrincipalType.STAFF, staffUserId, null, null, authenticatedAt, List.of("mfa"))));
		try {
			return MarketScope.call(market(market), action);
		}
		finally {
			SecurityContextHolder.clearContext();
		}
	}

	public FakeOtpSender sms() {
		return sms;
	}

	public JdbcTemplate jdbc() {
		return jdbc;
	}

}
