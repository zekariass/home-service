package com.homeservice.contractcheck;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.OpenApiContract;
import com.homeservice.api.OpenApiSurface;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The contract check of {@code ApiContractIntegrationTest}, run against a fixture controller and
 * fixture contracts instead of the application, so it needs no database: a controller that
 * matches its contract passes, also where its requests are looser than the contract allows
 * ({@code matching.yaml}), and each kind of difference between controller and contract is reported
 * ({@code drifted.yaml}). springdoc derives the implemented document as it does for the
 * application, with the same nullable-property setting as {@code config/application-test.yaml}.
 * <p>
 * This package is outside {@code com.homeservice.api}, so the application never scans the fixture
 * controller.
 */
@WebMvcTest(properties = "springdoc.model-converters.java-nullable-property-customizer.enabled=true")
@ImportAutoConfiguration({ SpringDocConfiguration.class, SpringDocConfigProperties.class,
		SpringDocWebMvcConfiguration.class })
class ContractCheckTests {

	private static final Path FIXTURES = Path.of("src", "test", "resources", "contract-check");

	/** Stands for the parameters a filter handles, such as {@code X-Market} in the real check. */
	private static final Set<String> FILTER_PARAMETERS = Set.of("header x-trace");

	@Autowired
	OpenApiWebMvcResource openApiResource;

	@Test
	void aControllerThatMatchesItsContractHasNoDifferences() throws Exception {
		assertThat(differences("matching.yaml")).isEmpty();
	}

	@Test
	void everyDifferenceBetweenControllerAndContractIsReported() throws Exception {
		assertThat(differences("drifted.yaml")).containsExactlyInAnyOrder(
				"DELETE /fixture/widgets/{id}: implemented, but not in the contract",
				"GET /fixture/widgets: parameter query kind is implemented (string enum [ROUND, SQUARE]), but not in "
						+ "the contract",
				"GET /fixture/widgets: parameter query page is in the contract (integer), but not implemented",
				"GET /fixture/widgets: parameter query search #maxLength is 10 in the contract, but 20 in the "
						+ "implementation",
				"GET /fixture/widgets/{id}: parameter path id is string in the contract, but string(uuid) in the "
						+ "implementation",
				"GET /fixture/widgets/{id}: response 200 $.colour is in the contract (string), but not implemented",
				"GET /fixture/widgets/{id}: response 200 $.kind is string enum [ROUND, SQUARE, TRIANGLE] in the "
						+ "contract, but string enum [ROUND, SQUARE] in the implementation",
				"GET /fixture/widgets/{id}: response 200 $.labels is implemented (object), but not in the contract",
				"GET /fixture/widgets/{id}: response 200 $.name is string, may be null or missing in the contract, but "
						+ "string in the implementation",
				"GET /fixture/widgets/{id}: response 200 $.size is string in the contract, but integer in the "
						+ "implementation",
				"POST /fixture/widgets: request $.code #pattern is implemented (^[A-Z]+$), but not in the contract",
				"POST /fixture/widgets: request $.name #maxLength is 40 in the contract, but 50 in the implementation",
				"POST /fixture/widgets: request $.name #nullable is in the contract (yes), but not implemented",
				"POST /fixture/widgets: request $.name #required is implemented (yes), but not in the contract",
				"POST /fixture/widgets: request $.size is implemented (integer), but not in the contract",
				"POST /fixture/widgets: request body #required is implemented (yes), but not in the contract",
				"POST /fixture/widgets: response 200 is in the contract (with a body), but not implemented",
				"POST /fixture/widgets: response 201 is implemented (with a body), but not in the contract",
				"PUT /fixture/widgets/{id}: in the contract, but not implemented");
	}

	private List<String> differences(String fixture) throws Exception {
		OpenApiContract contract = OpenApiContract.load(FIXTURES.resolve(fixture));
		byte[] json = openApiResource.openapiJson(new MockHttpServletRequest(), "/v3/api-docs", Locale.ROOT);
		OpenApiContract implemented = OpenApiContract
			.of(JsonMapper.shared().readValue(json, new TypeReference<Map<String, Object>>() {
			}));
		return OpenApiSurface.differences(OpenApiSurface.of(contract, path -> true, FILTER_PARAMETERS),
				OpenApiSurface.of(implemented, path -> true, FILTER_PARAMETERS, true));
	}

	@SpringBootConfiguration
	@Import(WidgetController.class)
	static class FixtureApplication {

	}

	enum Kind {

		ROUND, SQUARE

	}

	record Widget(UUID id, String name, int size, Kind kind, Map<String, String> labels, @Nullable Widget parent) {
	}

	record WidgetList(List<Widget> items) {
	}

	record NewWidget(@NotBlank @Size(max = 50) String name, @Min(1) @Max(10) int size, @Nullable String note,
			@Pattern(regexp = "^[A-Z]+$") @Nullable String code) {
	}

	@RestController
	@RequestMapping("/fixture/widgets")
	static class WidgetController {

		@GetMapping
		WidgetList listWidgets(@RequestParam(required = false) @Nullable Kind kind,
				@RequestParam(required = false) @Size(max = 20) @Nullable String search,
				@RequestParam(required = false) @Nullable String sort) {
			return new WidgetList(List.of());
		}

		@PostMapping
		@ResponseStatus(HttpStatus.CREATED)
		Widget createWidget(@Valid @RequestBody NewWidget widget) {
			return new Widget(UUID.randomUUID(), widget.name(), widget.size(), Kind.ROUND, Map.of(), null);
		}

		@GetMapping("/{id}")
		Widget getWidget(@PathVariable UUID id) {
			return new Widget(id, "Fixture", 1, Kind.ROUND, Map.of(), null);
		}

		@DeleteMapping("/{id}")
		@ResponseStatus(HttpStatus.NO_CONTENT)
		void deleteWidget(@PathVariable UUID id) {
		}

	}

}
