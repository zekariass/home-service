package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every implemented {@code /api} endpoint is in the OpenAPI contract, and every operation in the
 * contract is implemented. Response shapes are checked per module (for example
 * {@code MarketsContractIntegrationTest}). P0.06 replaces this with the contract pipeline.
 */
@IntegrationTest
class ApiContractIntegrationTest {

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMapping;

	@Test
	void implementedEndpointsAndContractOperationsMatch() {
		Set<String> implemented = new TreeSet<>();
		handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
			.filter(pattern -> pattern.startsWith("/api/"))
			.forEach(pattern -> info.getMethodsCondition().getMethods()
				.forEach(method -> implemented.add(method.name() + " " + pattern))));

		assertThat(implemented).isNotEmpty();
		assertThat(implemented).containsExactlyInAnyOrderElementsOf(OpenApiContract.load().operations());
	}

}
