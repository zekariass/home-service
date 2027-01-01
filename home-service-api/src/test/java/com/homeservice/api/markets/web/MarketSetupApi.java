package com.homeservice.api.markets.web;

import java.util.LinkedHashMap;
import java.util.Map;

import com.homeservice.api.OpenApiContract;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.shared.id.UuidV7;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Calls the market set-up operations over HTTP and checks each answer against the contract: its
 * status, its documented headers and its body's schema (markets.yaml).
 */
final class MarketSetupApi {

	private final IdentityApi api;

	private final OpenApiContract contract = OpenApiContract.load();

	MarketSetupApi(int port) {
		this.api = new IdentityApi(port);
	}

	IdentityApi.Answer call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String token, int status) {
		return call(method, path, contractPath, body, token, status, Map.of(), null);
	}

	IdentityApi.Answer call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String token, int status, Map<String, String> headers, @Nullable String market) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token, headers);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		if (!answer.body().isEmpty()) {
			Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
			assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
				.as(method + " " + path + ": " + answer.body())
				.isEmpty();
		}
		return answer;
	}

	/** A call with a fresh Idempotency-Key. */
	IdentityApi.Answer idempotent(HttpMethod method, String path, String contractPath, Object body, String token,
			int status) {
		return call(method, path, contractPath, body, token, status, key(), null);
	}

	static Map<String, String> key() {
		return Map.of("Idempotency-Key", "test-key-" + UuidV7.next());
	}

	static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

	IdentityApi raw() {
		return this.api;
	}

}
