package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The implemented API matches the OpenAPI contract in {@code contracts/openapi/} (Plan §1.4,
 * P0.06): changing a controller without changing the contract fails this test, and so does a
 * contract operation that is not implemented.
 * <p>
 * springdoc (a test-scope dependency) derives an OpenAPI document from the running application's
 * controllers and response types, and {@link OpenApiSurface} compares what the code determines
 * (operations, parameters, request bodies, success statuses and body schemas) with the contract.
 * The parameters in {@code modules/shared.yaml}, such as {@code X-Market}, are handled by filters
 * for every request, so neither side's copy of them is compared. What springdoc cannot derive
 * (required properties, patterns, error responses, headers) is checked against real responses by
 * each module's behaviour tests, for example {@code MarketsContractIntegrationTest}.
 */
@IntegrationTest
class ApiContractIntegrationTest {

	/** The application's own API; actuator and springdoc's endpoints are not part of the contract. */
	private static final String API = "/api/";

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMapping;

	@Autowired
	OpenApiWebMvcResource openApiResource;

	private final OpenApiContract contract = OpenApiContract.load();

	@Test
	void implementedEndpointsAndContractOperationsMatch() {
		Set<String> implemented = new TreeSet<>();
		handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
			.filter(pattern -> pattern.startsWith(API))
			.forEach(pattern -> info.getMethodsCondition().getMethods()
				.forEach(method -> implemented.add(method.name() + " " + pattern))));

		assertThat(implemented).isNotEmpty();
		assertThat(implemented).containsExactlyInAnyOrderElementsOf(contract.operations());
	}

	@Test
	void implementedApiMatchesTheContract() throws Exception {
		Set<String> filterParameters = OpenApiSurface.parameterKeys(contract,
				contract.at("./modules/shared.yaml#/components/parameters"));
		OpenApiSurface documented = OpenApiSurface.of(contract, path -> true, filterParameters);
		OpenApiSurface implemented = OpenApiSurface.of(implementedDocument(), path -> path.startsWith(API),
				filterParameters);

		assertThat(implemented.operations()).isNotEmpty();
		assertThat(OpenApiSurface.differences(documented, implemented))
			.as("Differences between the implemented API and contracts/openapi/. Change the contract (a contract "
					+ "change is reviewed first, Plan §1.4) or the code so that they match")
			.isEmpty();
	}

	/** The OpenAPI document springdoc derives from the controllers, as served at /v3/api-docs. */
	private OpenApiContract implementedDocument() throws Exception {
		byte[] json = openApiResource.openapiJson(new MockHttpServletRequest(), "/v3/api-docs", Locale.ROOT);
		return OpenApiContract.of(JsonMapper.shared().readValue(json, new TypeReference<Map<String, Object>>() {
		}));
	}

}
