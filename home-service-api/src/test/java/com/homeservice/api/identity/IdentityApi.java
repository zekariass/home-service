package com.homeservice.api.identity;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A small HTTP client for the identity endpoints in integration tests: every call names the
 * market ({@code X-Market}) and, optionally, a bearer token, and returns the raw answer.
 */
public final class IdentityApi {

	/** Obviously fake phone numbers in the +251 range (AGENTS.md section 7: no personal data). */
	public static final String PHONE = "+251900000101";

	public static final String DEVICE = "test-device-0001";

	/**
	 * The test profile's website-server key (application.yaml, {@code home-service.website-server}):
	 * a well-known test value, not a secret.
	 */
	public static final String WEBSITE_KEY = "test-website-service-key-not-a-secret-00001";

	/** The headers the website's server sends: its key and the visitor's address. */
	public static Map<String, String> website(String serviceKey, String clientIp) {
		return Map.of("X-Service-Key", serviceKey, "X-Client-IP", clientIp);
	}

	private final RestClient client;

	/**
	 * Uses the JDK HTTP client, which never retries. Apache HttpClient, when on the classpath,
	 * retries 429 and 503 answers after their {@code Retry-After}, which would hide the answer
	 * under test and wait for up to the lockout duration.
	 */
	public IdentityApi(int port) {
		this.client = RestClient.builder()
			.requestFactory(new JdkClientHttpRequestFactory())
			.baseUrl("http://localhost:" + port)
			.build();
	}

	public Answer post(String path, @Nullable Object body, @Nullable String market, @Nullable String token) {
		return exchange(HttpMethod.POST, path, body, market, token);
	}

	public Answer get(String path, @Nullable String market, @Nullable String token) {
		return exchange(HttpMethod.GET, path, null, market, token);
	}

	public Answer delete(String path, @Nullable String market, @Nullable String token) {
		return exchange(HttpMethod.DELETE, path, null, market, token);
	}

	/** Requests a sign-in code in Ethiopia. */
	public Answer requestCode(String phone, String accountType) {
		return post("/api/v1/auth/otp/challenges", Map.of("phoneNumber", phone, "accountType", accountType), "ET", null);
	}

	/** Verifies a sign-in code in Ethiopia. */
	public Answer verifyCode(Object challengeId, String code, String device) {
		return post("/api/v1/auth/otp/verifications",
				Map.of("challengeId", challengeId.toString(), "code", code, "deviceId", device), "ET", null);
	}

	public Answer refresh(String refreshToken, String device) {
		return post("/api/v1/auth/tokens/refresh", Map.of("refreshToken", refreshToken, "deviceId", device), "ET", null);
	}

	public Answer me(String token) {
		return get("/api/v1/auth/me", null, token);
	}

	public Answer exchange(HttpMethod method, String path, @Nullable Object body, @Nullable String market,
			@Nullable String token) {
		return exchange(method, path, body, market, token, Map.of());
	}

	/** An exchange with extra request headers. */
	public Answer exchange(HttpMethod method, String path, @Nullable Object body, @Nullable String market,
			@Nullable String token, Map<String, String> extraHeaders) {
		RestClient.RequestBodySpec request = client.method(method).uri(path).headers(headers -> {
			extraHeaders.forEach(headers::set);
			if (market != null) {
				headers.set("X-Market", market);
			}
			if (token != null) {
				headers.setBearerAuth(token);
			}
		});
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).body(JsonMapper.shared().writeValueAsString(body));
		}
		return request.exchange((req, response) -> new Answer(response.getStatusCode().value(), response.getHeaders(),
				new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	/** An HTTP answer. */
	public record Answer(int status, HttpHeaders headers, String body) {

		public Map<String, Object> json() {
			return body.isEmpty() ? new LinkedHashMap<>() : JsonMapper.shared().readValue(body, new TypeReference<>() { });
		}

		public @Nullable Object parsed() {
			return body.isEmpty() ? null : JsonMapper.shared().readValue(body, Object.class);
		}

		public String string(String field) {
			return String.valueOf(json().get(field));
		}

		public String contentType() {
			return String.valueOf(headers.getContentType());
		}

	}

}
