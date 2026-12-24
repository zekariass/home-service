package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.ApprovalService;
import com.homeservice.api.identity.ApprovalView;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.NewApprovalRequest;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.session.AccessTokenIssuer;
import com.homeservice.api.shared.time.TestClock;

/**
 * Staff permissions limited to a market, and maker-checker approvals, over HTTP (acceptance
 * criteria: a staff user without the market permission gets 403; a maker cannot approve their own
 * request). Staff sign-in waits for D5, so staff tokens are issued here directly, as staff sign-in
 * would after MFA.
 */
@IntegrationTest
class StaffAccessIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T11:00:00Z");

	static final String APPROVE_REFUND = "billing.approve-refund";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApprovalService approvals;

	@Autowired
	MarketPermissions permissions;

	@Autowired
	AccessTokenIssuer accessTokens;

	IdentityApi api;

	IdentityTestData data;

	UUID maker;

	UUID checker;

	@BeforeEach
	void setUp() {
		api = new IdentityApi(port);
		data = IdentityTestData.from(context);
		data.reset();
		clock.fixAt(T0);
		maker = data.staffUser("maker", List.of("ET"), "billing.request-refund", APPROVE_REFUND);
		checker = data.staffUser("checker", List.of("ET"), APPROVE_REFUND);
	}

	@AfterEach
	void tearDown() {
		clock.useSystemTime();
		data.reset();
	}

	@Test
	void aCheckerWithThePermissionInTheMarketApproves() {
		ApprovalView request = requestRefundApproval("ET");

		Answer decided = decide(checker, request.id(), "ET", "APPROVE");

		assertThat(decided.status()).isEqualTo(200);
		assertThat(decided.json()).containsEntry("status", "APPROVED")
			.containsEntry("makerId", maker.toString())
			.containsEntry("checkerId", checker.toString())
			.containsEntry("decidedAt", T0.toString());
		assertThat(data.asStaff(maker, "ET", T0, () -> approvals.get(request.id())).status().name()).isEqualTo("APPROVED");
	}

	@Test
	void aStaffUserWithoutThePermissionGets403() {
		UUID support = data.staffUser("support", List.of("ET"), "support.read-complaints");
		UUID noRoles = data.staffUser("no-roles", List.of());
		ApprovalView request = requestRefundApproval("ET");

		Answer withOtherPermission = decide(support, request.id(), "ET", "APPROVE");
		Answer withoutRoles = decide(noRoles, request.id(), "ET", "APPROVE");

		assertThat(withOtherPermission.status()).isEqualTo(403);
		assertThat(withOtherPermission.json()).containsEntry("detail",
				"The signed-in user does not have the permission for this action in this market.");
		assertThat(withoutRoles.status()).isEqualTo(403);
		assertThat(pendingCount()).isEqualTo(1);
	}

	@Test
	void aPermissionInOneMarketDoesNotCountInAnother() {
		UUID ugandaMaker = data.staffUser("ug-maker", List.of("UG"), APPROVE_REFUND);
		ApprovalView inUganda = data.asStaff(ugandaMaker, "UG", T0, () -> approvals.request(refund()));

		Answer answer = decide(checker, inUganda.id(), "UG", "APPROVE");

		assertThat(answer.status()).isEqualTo(403);
		assertThat(data.asStaff(checker, "ET", T0, () -> permissions.has(Permission.of(APPROVE_REFUND)))).isTrue();
		assertThat(data.asStaff(checker, "UG", T0, () -> permissions.has(Permission.of(APPROVE_REFUND)))).isFalse();
	}

	@Test
	void anotherMarketsApprovalIsNotFound() {
		ApprovalView inEthiopia = requestRefundApproval("ET");

		assertThat(decide(checker, inEthiopia.id(), "UG", "APPROVE").status()).isEqualTo(404);
	}

	@Test
	void aMakerCannotApproveOrRejectTheirOwnRequestEvenWithThePermission() {
		ApprovalView request = requestRefundApproval("ET");

		Answer approve = decide(maker, request.id(), "ET", "APPROVE");
		Answer reject = decide(maker, request.id(), "ET", "REJECT");

		assertThat(approve.status()).isEqualTo(403);
		assertThat(approve.json()).containsEntry("detail", "The maker of a request cannot decide it.");
		assertThat(reject.status()).isEqualTo(403);
		assertThat(pendingCount()).isEqualTo(1);
	}

	@Test
	void theDatabaseAlsoRefusesAMakerAsChecker() {
		ApprovalView request = requestRefundApproval("ET");

		assertThatThrownBy(() -> data.jdbc().update(
				"update approval_requests set status = 'APPROVED', checker_id = maker_id, decided_at = now() where id = ?",
				request.id()))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aRequestIsDecidedOnlyOnce() {
		ApprovalView request = requestRefundApproval("ET");
		UUID secondChecker = data.staffUser("checker-2", List.of("ET"), APPROVE_REFUND);
		assertThat(decide(checker, request.id(), "ET", "REJECT").status()).isEqualTo(200);

		Answer again = decide(secondChecker, request.id(), "ET", "APPROVE");

		assertThat(again.status()).isEqualTo(409);
		assertThat(data.asStaff(maker, "ET", T0, () -> approvals.get(request.id())).status().name()).isEqualTo("REJECTED");
	}

	@Test
	void theListShowsOnlyRequestsTheCallerCanDecide() {
		ApprovalView refund = requestRefundApproval("ET");
		data.asStaff(maker, "ET", T0, () -> approvals.request(new NewApprovalRequest("pricing.publish-version",
				"pricing-version", UUID.randomUUID(), "Publish pricing version 4 (illustrative)",
				Permission.of("pricing.approve-publish"))));

		Answer checkerList = api.get("/api/v1/approvals", "ET", token(checker));
		Answer makerList = api.get("/api/v1/approvals", "ET", token(maker));

		assertThat(checkerList.status()).isEqualTo(200);
		assertThat(checkerList.json()).extractingByKey("items").asList().hasSize(1)
			.first().asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsEntry("id", refund.id().toString())
			.doesNotContainKey("checkerId");
		assertThat(makerList.json()).extractingByKey("items").asList().isEmpty();
	}

	@Test
	void staffNameTheMarketTheyActIn() {
		Answer noMarket = api.get("/api/v1/approvals", null, token(checker));

		assertThat(noMarket.status()).isEqualTo(400);
		assertThat(noMarket.json()).containsEntry("detail", "The X-Market header is required.");
	}

	@Test
	void theCurrentPrincipalListsAStaffUsersPermissionsInTheNamedMarket() {
		Answer inEthiopia = api.get("/api/v1/auth/me", "ET", token(maker));
		Answer inUganda = api.get("/api/v1/auth/me", "UG", token(maker));

		assertThat(inEthiopia.status()).isEqualTo(200);
		assertThat(inEthiopia.json()).containsEntry("principalType", "STAFF")
			.containsEntry("permissions", List.of(APPROVE_REFUND, "billing.request-refund"))
			.containsEntry("authenticationMethods", List.of("pwd", "mfa"))
			.doesNotContainKeys("marketId", "sessionId");
		assertThat(inUganda.json()).containsEntry("permissions", List.of());
	}

	@Test
	void aDisabledStaffUserLosesTheirAccessAtOnce() {
		ApprovalView request = requestRefundApproval("ET");
		String issuedBefore = token(checker);
		data.jdbc().update("update staff_users set status = 'DISABLED' where id = ?", checker);

		assertThat(decide(checker, request.id(), "ET", "APPROVE").status()).isEqualTo(401);
		assertThat(api.get("/api/v1/auth/me", "ET", issuedBefore).status()).isEqualTo(401);
		assertThat(pendingCount()).isEqualTo(1);
		data.asStaff(checker, "ET", T0, () -> {
			assertThat(permissions.has(Permission.of(APPROVE_REFUND))).isFalse();
			return null;
		});
	}

	@Test
	void aMakerIsAnActiveStaffUserWithARoleInTheMarket() {
		UUID ugandaOnly = data.staffUser("ug-only", List.of("UG"), APPROVE_REFUND);
		UUID noRoles = data.staffUser("no-roles", List.of());

		assertThatExceptionOfType(AccessNotPermittedException.class)
			.isThrownBy(() -> data.asStaff(ugandaOnly, "ET", T0, () -> approvals.request(refund())));
		assertThatExceptionOfType(AccessNotPermittedException.class)
			.isThrownBy(() -> data.asStaff(noRoles, "ET", T0, () -> approvals.request(refund())));
		data.jdbc().update("update staff_users set status = 'DISABLED' where id = ?", maker);
		assertThatExceptionOfType(AccessNotPermittedException.class)
			.isThrownBy(() -> data.asStaff(maker, "ET", T0, () -> approvals.request(refund())));
		assertThat(pendingCount()).isZero();

		assertThat(data.asStaff(ugandaOnly, "UG", T0, () -> approvals.request(refund())).id()).isNotNull();
	}

	@Test
	void aStaffTokenWithoutMfaIsRefused() {
		String withoutMfa = accessTokens.issueForStaff(checker, T0, List.of("pwd")).value();

		assertThat(api.get("/api/v1/auth/me", "ET", withoutMfa).status()).isEqualTo(401);
	}

	@Test
	void staffHaveNoCustomerSessionOrStepUp() {
		assertThat(api.delete("/api/v1/auth/sessions/current", null, token(checker)).status()).isEqualTo(403);
		assertThat(api.post("/api/v1/auth/step-up/challenges", null, null, token(checker)).status()).isEqualTo(403);
	}

	private ApprovalView requestRefundApproval(String market) {
		return data.asStaff(maker, market, T0, () -> approvals.request(refund()));
	}

	private static NewApprovalRequest refund() {
		return new NewApprovalRequest("billing.manual-refund", "refund", UUID.randomUUID(),
				"Manual refund to a mobile-money wallet (illustrative)", Permission.of(APPROVE_REFUND));
	}

	private Answer decide(UUID staffUser, UUID approvalId, String market, String decision) {
		return api.post("/api/v1/approvals/" + approvalId + "/decision", Map.of("decision", decision, "reason", "Checked."),
				market, token(staffUser));
	}

	private String token(UUID staffUser) {
		return data.staffToken(staffUser, T0);
	}

	private Integer pendingCount() {
		return data.jdbc().queryForObject("select count(*) from approval_requests where status = 'PENDING'", Integer.class);
	}

}
