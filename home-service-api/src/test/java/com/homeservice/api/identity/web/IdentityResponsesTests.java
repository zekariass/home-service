package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.identity.ApprovalStatus;
import com.homeservice.api.identity.ApprovalView;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.identity.session.IssuedAccessToken;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The identity response records type their enum fields, so the OpenAPI document derived from the
 * code lists the contract's enum values, and still serialise them as the contract says.
 */
class IdentityResponsesTests {

	private static final Instant NOW = Instant.parse("2027-01-01T08:00:00Z");

	@Test
	void anAccessTokenHasTheBearerTokenType() {
		AuthResponses.AccessToken token = AuthResponses.AccessToken
			.from(new IssuedAccessToken("not-a-real-token", NOW.plusSeconds(300), 300));

		assertThat(token.tokenType()).isEqualTo(AuthResponses.TokenType.BEARER);
		assertThat(json(token)).containsEntry("tokenType", "Bearer");
	}

	@Test
	void aPrincipalKeepsItsTypeAndSerialisesItByName() {
		AuthenticatedUser staff = new AuthenticatedUser(PrincipalType.STAFF, UUID.randomUUID(), null, null, NOW,
				List.of("mfa"));

		AuthResponses.Principal principal = AuthResponses.Principal.from(staff, List.of());

		assertThat(principal.principalType()).isEqualTo(PrincipalType.STAFF);
		assertThat(json(principal)).containsEntry("principalType", "STAFF");
	}

	@Test
	void anApprovalKeepsItsStatusAndSerialisesItByName() {
		ApprovalView pending = new ApprovalView(UUID.randomUUID(), "pricing.publish", "config_version",
				UUID.randomUUID(), "Publish an illustrative price list (example)", new Permission("pricing.approve"),
				ApprovalStatus.PENDING, UUID.randomUUID(), NOW, null, null, null);

		ApprovalController.ApprovalResponse approval = ApprovalController.ApprovalResponse.from(pending);

		assertThat(approval.status()).isEqualTo(ApprovalStatus.PENDING);
		assertThat(json(approval)).containsEntry("status", "PENDING").doesNotContainKey("checkerId");
	}

	private static Map<String, Object> json(Object response) {
		return JsonMapper.shared().readValue(JsonMapper.shared().writeValueAsString(response),
				new TypeReference<Map<String, Object>>() {
				});
	}

}
