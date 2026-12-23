package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class HomeServiceApiApplicationTests {

	@LocalServerPort
	int port;

	@Test
	void healthReportsDatabaseAndRedisUp() {
		Map<String, Object> health = client().get().uri("/actuator/health")
			.retrieve()
			.body(new ParameterizedTypeReference<>() { });

		assertThat(health).containsEntry("status", "UP");
		assertThat(health).extractingByKey("components")
			.asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
			.containsKeys("db", "redis");
		assertThat(componentStatus(health, "db")).isEqualTo("UP");
		assertThat(componentStatus(health, "redis")).isEqualTo("UP");
	}

	@Test
	void everythingExceptHealthAndInfoIsDenied() {
		HttpStatusCode status = client().get().uri("/anything")
			.exchange((request, response) -> response.getStatusCode());

		assertThat(status.value()).isIn(401, 403);
	}

	private RestClient client() {
		return RestClient.create("http://localhost:" + port);
	}

	@SuppressWarnings("unchecked")
	private static Object componentStatus(Map<String, Object> health, String component) {
		Map<String, Object> components = (Map<String, Object>) health.get("components");
		return ((Map<String, Object>) components.get(component)).get("status");
	}

}
