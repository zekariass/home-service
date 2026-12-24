package com.homeservice.api.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.identity.ApprovalService;
import com.homeservice.api.identity.ApprovalView;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityApi.Answer;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.identity.NewApprovalRequest;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.time.TestClock;

/**
 * The identity endpoints answer exactly as {@code contracts/openapi/modules/identity.yaml} says:
 * the documented status, media type and headers, and a body matching the documented schema, for
 * success and for each documented error. Every documented example matches its schema too.
 */
@IntegrationTest
class IdentityContractIntegrationTest {

	static final Instant T0 = Instant.parse("2026-12-24T13:00:00Z");

	static final Path IDENTITY = Path.of("..", "contracts", "openapi", "modules", "identity.yaml").toAbsolutePath().normalize();

	static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ApprovalService approvals;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityApi api;

	IdentityTestData data;

	@BeforeEach
	void setUp() {
		api = new IdentityApi(port);
		data = IdentityTestData.from(context);
		data.reset();
		clock.fixAt(T0);
	}

	@AfterEach
	void tearDown() {
		clock.useSystemTime();
		data.reset();
	}

	@Test
	void signInResponsesMatchTheContract() {
		String challenges = "/api/v1/auth/otp/challenges";
		String verifications = "/api/v1/auth/otp/verifications";
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		matches("POST", challenges, challenge, 202);
		matches("POST", challenges, api.requestCode("not-a-phone", "CUSTOMER"), 400);
		matches("POST", challenges, api.requestCode(IdentityApi.PHONE, "CUSTOMER"), 429);

		String id = challenge.string("challengeId");
		matches("POST", verifications, api.verifyCode(id, "x", IdentityApi.DEVICE), 400);
		matches("POST", verifications, api.verifyCode(id, OtpSignInIntegrationTest.wrongCode(code(challenge)), IdentityApi.DEVICE), 401);
		Answer signedIn = api.verifyCode(id, code(challenge), IdentityApi.DEVICE);
		matches("POST", verifications, signedIn, 200);

		clock.advance(Duration.ofMinutes(1));
		Answer second = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		data.jdbc().update("update user_accounts set status = 'DISABLED'");
		matches("POST", verifications, api.verifyCode(second.string("challengeId"), code(second), IdentityApi.DEVICE), 403);

		lockPhone();
		matches("POST", verifications, api.verifyCode(second.string("challengeId"), code(second), IdentityApi.DEVICE), 429);
	}

	@Test
	void sessionResponsesMatchTheContract() {
		Answer signedIn = signIn();
		String token = signedIn.string("accessToken");
		String refresh = "/api/v1/auth/tokens/refresh";
		matches("POST", refresh, api.refresh("", IdentityApi.DEVICE), 400);
		matches("POST", refresh, api.refresh("hsrt_unknown", IdentityApi.DEVICE), 401);
		Answer refreshed = api.refresh(signedIn.string("refreshToken"), IdentityApi.DEVICE);
		matches("POST", refresh, refreshed, 200);
		token = refreshed.string("accessToken");

		matches("GET", "/api/v1/auth/me", api.me(token), 200);
		matches("GET", "/api/v1/auth/me", api.get("/api/v1/auth/me", "UG", token), 403);
		matches("GET", "/api/v1/auth/me", api.get("/api/v1/auth/me", null, null), 401);

		String current = "/api/v1/auth/sessions/current";
		UUID staff = data.staffUser("contract-staff", List.of("ET"));
		matches("DELETE", current, api.delete(current, null, data.staffToken(staff, T0)), 403);
		matches("GET", "/api/v1/auth/me", api.get("/api/v1/auth/me", "ET", data.staffToken(staff, T0)), 200);
		matches("DELETE", current, api.delete(current, null, token), 204);
		matches("DELETE", current, api.delete(current, null, token), 401);
	}

	@Test
	void stepUpResponsesMatchTheContract() {
		String token = signIn().string("accessToken");
		String challenges = "/api/v1/auth/step-up/challenges";
		String verifications = "/api/v1/auth/step-up/verifications";
		UUID staff = data.staffUser("contract-staff", List.of("ET"));

		matches("POST", challenges, api.post(challenges, null, null, token), 429);
		matches("POST", challenges, api.post(challenges, null, null, null), 401);
		matches("POST", challenges, api.post(challenges, null, "ET", data.staffToken(staff, T0)), 403);
		clock.advance(Duration.ofMinutes(1));
		Answer challenge = api.post(challenges, null, null, token);
		matches("POST", challenges, challenge, 202);

		String id = challenge.string("challengeId");
		matches("POST", verifications, api.post(verifications, Map.of("challengeId", id), null, token), 400);
		matches("POST", verifications, api.post(verifications, Map.of("challengeId", id, "code", "000000"), null, null), 401);
		matches("POST", verifications,
				api.post(verifications, Map.of("challengeId", id, "code", "000000"), "ET", data.staffToken(staff, T0)), 403);
		matches("POST", verifications, api.post(verifications,
				Map.of("challengeId", id, "code", OtpSignInIntegrationTest.wrongCode(code(challenge))), null, token), 401);
		matches("POST", verifications, api.post(verifications, Map.of("challengeId", id, "code", code(challenge)), null, token), 200);

		clock.advance(Duration.ofMinutes(1));
		Answer another = api.post(challenges, null, null, token);
		lockPhone();
		matches("POST", verifications,
				api.post(verifications, Map.of("challengeId", another.string("challengeId"), "code", code(another)), null, token),
				429);
	}

	@Test
	void approvalResponsesMatchTheContract() {
		UUID maker = data.staffUser("contract-maker", List.of("ET"), "billing.approve-refund");
		UUID checker = data.staffUser("contract-checker", List.of("ET"), "billing.approve-refund");
		UUID other = data.staffUser("contract-other", List.of("ET"), "support.read-complaints");
		ApprovalView request = data.asStaff(maker, "ET", T0, () -> approvals.request(new NewApprovalRequest(
				"billing.manual-refund", "refund", UUID.randomUUID(), "Manual refund (illustrative)",
				Permission.of("billing.approve-refund"))));
		String customer = signIn().string("accessToken");
		String list = "/api/v1/approvals";
		String decision = "/api/v1/approvals/{approvalId}/decision";
		String decide = "/api/v1/approvals/" + request.id() + "/decision";
		Map<String, String> approve = Map.of("decision", "APPROVE");

		matches("GET", list, api.get(list, "ET", data.staffToken(checker, T0)), 200);
		matches("GET", list, api.get(list, null, data.staffToken(checker, T0)), 400);
		matches("GET", list, api.get(list, null, null), 401);
		matches("GET", list, api.get(list, null, customer), 403);

		matches("POST", decision, api.post(decide, Map.of("decision", "MAYBE"), "ET", data.staffToken(checker, T0)), 400);
		matches("POST", decision, api.post(decide, approve, "ET", null), 401);
		matches("POST", decision, api.post(decide, approve, "ET", data.staffToken(other, T0)), 403);
		matches("POST", decision, api.post(decide, approve, "ET", data.staffToken(maker, T0)), 403);
		matches("POST", decision,
				api.post("/api/v1/approvals/" + UUID.randomUUID() + "/decision", approve, "ET", data.staffToken(checker, T0)), 404);
		matches("POST", decision, api.post(decide, approve, "ET", data.staffToken(checker, T0)), 200);
		matches("POST", decision, api.post(decide, approve, "ET", data.staffToken(checker, T0)), 409);
	}

	@Test
	@SuppressWarnings("unchecked")
	void documentedExamplesMatchTheirSchemas() {
		Map<String, Object> paths = (Map<String, Object>) contract.at("./modules/identity.yaml#/paths").node();
		int examples = 0;
		for (Map.Entry<String, Object> path : paths.entrySet()) {
			for (Map.Entry<String, Object> operation : ((Map<String, Object>) path.getValue()).entrySet()) {
				if (!METHODS.contains(operation.getKey())) {
					continue;
				}
				Map<String, Object> details = (Map<String, Object>) operation.getValue();
				if (details.get("requestBody") instanceof Map<?, ?> body) {
					Map<String, Object> json = (Map<String, Object>) ((Map<String, Object>) body.get("content")).get("application/json");
					assertThat(contract.violations(json.get("example"),
							new OpenApiContract.Node((Map<String, Object>) json.get("schema"), IDENTITY)))
						.as("request example of %s %s", operation.getKey(), path.getKey()).isEmpty();
					examples++;
				}
				for (Map.Entry<String, Object> response : ((Map<String, Object>) details.get("responses")).entrySet()) {
					Map<String, Object> raw = (Map<String, Object>) response.getValue();
					if (!raw.containsKey("$ref") && !raw.containsKey("content")) {
						continue;
					}
					OpenApiContract.Response documented = contract.response(operation.getKey(), path.getKey(),
							Integer.parseInt(response.getKey()));
					for (String mediaType : documented.mediaTypes()) {
						assertThat(documented.example(mediaType)).as("example of %s %s %s", operation.getKey(), path.getKey(),
								response.getKey()).isNotNull();
						assertThat(contract.violations(documented.example(mediaType), documented.schema(mediaType)))
							.as("example of %s %s %s", operation.getKey(), path.getKey(), response.getKey()).isEmpty();
						examples++;
					}
				}
			}
		}
		assertThat(examples).isGreaterThan(40);
	}

	private void matches(String method, String contractPath, Answer answer, int status) {
		assertThat(answer.status()).as("%s %s: %s", method, contractPath, answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = contract.response(method, contractPath, status);
		assertThat(documented.headers()).as("headers of %s %s %s", method, contractPath, status)
			.allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header).isNotNull());
		if (status == 204) {
			assertThat(answer.body()).isEmpty();
			return;
		}
		assertThat(documented.mediaTypes()).containsExactly(answer.contentType());
		assertThat(contract.violations(answer.parsed(), documented.schema(answer.contentType())))
			.as("%s %s %s", method, contractPath, status).isEmpty();
	}

	private Answer signIn() {
		Answer challenge = api.requestCode(IdentityApi.PHONE, "CUSTOMER");
		Answer signedIn = api.verifyCode(challenge.string("challengeId"), code(challenge), IdentityApi.DEVICE);
		assertThat(signedIn.status()).isEqualTo(200);
		return signedIn;
	}

	private void lockPhone() {
		data.jdbc().update("update otp_guards set locked_until = ?", Timestamp.from(clock.instant().plusSeconds(600)));
	}

	private String code(Answer challenge) {
		return data.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
	}

}
