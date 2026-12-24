package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The implemented API matches the OpenAPI contract in {@code contracts/openapi/} (Plan §1.4,
 * P0.06): changing a controller without changing the contract fails this test, and so does a
 * contract operation that is not implemented, unless the contract marks it
 * {@code x-implementation: planned}. Implementing a planned operation fails it too, until the
 * marker is removed. "Implemented" means mapped in this test's application context, so every
 * controller of the application must be loaded in the {@code test} profile: a controller that
 * only some configurations load ({@code @ConditionalOnProperty}, {@code @Profile}) would otherwise
 * be compared with nothing, and marking its operations planned would hide them from both this test
 * and the breaking-change check while they serve traffic.
 * <p>
 * springdoc (a test-scope dependency) derives an OpenAPI document from the running application's
 * controllers and response types, and {@link OpenApiSurface} compares what the code determines
 * (operations, parameters, request bodies with their Bean Validation limits, success statuses, and
 * body schemas with which response properties are guaranteed) with the contract. The parameters in
 * {@code modules/shared.yaml}, such as {@code X-Market}, are handled by filters for every request,
 * so neither side's copy of them is compared. What springdoc cannot derive (error responses,
 * headers, response patterns) is checked against real responses by each module's behaviour tests,
 * for example {@code MarketsContractIntegrationTest}.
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

	@Autowired
	ApplicationContext applicationContext;

	private final OpenApiContract contract = OpenApiContract.load();

	@Test
	void implementedEndpointsAndContractOperationsMatch() {
		Set<String> implemented = new TreeSet<>();
		handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
			.filter(pattern -> pattern.startsWith(API))
			.forEach(pattern -> info.getMethodsCondition().getMethods()
				.forEach(method -> implemented.add(method.name() + " " + pattern))));

		Set<String> planned = contract.plannedOperations();
		Set<String> expected = new TreeSet<>(contract.operations());
		expected.removeAll(planned);

		assertThat(implemented).isNotEmpty();
		// Not doesNotContainAnyElementsOf: AssertJ rejects an empty iterable, and a contract may have
		// no planned operation.
		assertThat(implemented.stream().filter(planned::contains).toList())
			.as("Implemented operations that the contract marks x-implementation: planned; remove the marker")
			.isEmpty();
		assertThat(implemented).containsExactlyInAnyOrderElementsOf(expected);
	}

	@Test
	void everyControllerOfTheApplicationIsLoadedInTheTestProfile() throws URISyntaxException {
		Path mainClasses = classesFolder(HomeServiceApiApplication.class);
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
		Set<String> notLoaded = new TreeSet<>();
		for (var candidate : scanner.findCandidateComponents(HomeServiceApiApplication.class.getPackageName())) {
			Class<?> type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()),
					getClass().getClassLoader());
			if (classesFolder(type).equals(mainClasses) && applicationContext.getBeanNamesForType(type).length == 0) {
				notLoaded.add(type.getName());
			}
		}

		assertThat(notLoaded)
			.as("Controllers that the test profile does not load, so the contract test cannot compare them. Load "
					+ "every controller in the test profile (with a fake adapter if it needs one); never mark a "
					+ "loaded-only-sometimes controller's operations x-implementation: planned")
			.isEmpty();
	}

	/** The classes folder or jar a class was loaded from, to tell application classes from test classes. */
	private static Path classesFolder(Class<?> type) throws URISyntaxException {
		return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
	}

	@Test
	void implementedApiMatchesTheContract() throws Exception {
		Set<String> filterParameters = OpenApiSurface.parameterKeys(contract,
				contract.at("./modules/shared.yaml#/components/parameters"));
		OpenApiSurface documented = OpenApiSurface.of(contract, path -> true, filterParameters);
		OpenApiSurface implemented = OpenApiSurface.of(implementedDocument(), path -> path.startsWith(API),
				filterParameters, true);

		assertThat(implemented.operations()).isNotEmpty();
		assertThat(OpenApiSurface.differences(documented, implemented))
			.as("Differences between the implemented API and contracts/openapi/. Change the contract (a contract "
					+ "change is reviewed first, Plan §1.4) or the code so that they match")
			.isEmpty();
	}

	/**
	 * The comparison above takes every response property that is not {@code @Nullable} as present
	 * and not null. That holds only where nullness is declared: in {@code @NullMarked} packages.
	 */
	@Test
	void controllersAndTheTypesTheyReturnAreNullMarked() {
		Set<Class<?>> types = new TreeSet<>((a, b) -> a.getName().compareTo(b.getName()));
		handlerMapping.getHandlerMethods().forEach((info, handler) -> {
			if (info.getPatternValues().stream().anyMatch(pattern -> pattern.startsWith(API))) {
				types.add(handler.getBeanType());
				Method method = handler.getMethod();
				collect(method.getGenericReturnType(), types);
			}
		});

		assertThat(types).isNotEmpty()
			.allSatisfy(type -> assertThat(type.getPackage().isAnnotationPresent(NullMarked.class))
				.as("%s is in a @NullMarked package (add @NullMarked to its package-info.java)", type.getName())
				.isTrue());
	}

	/** The application's own classes in a type: records and their components, and type arguments. */
	private static void collect(Type type, Set<Class<?>> types) {
		if (type instanceof ParameterizedType parameterized) {
			collect(parameterized.getRawType(), types);
			for (Type argument : parameterized.getActualTypeArguments()) {
				collect(argument, types);
			}
		}
		else if (type instanceof Class<?> owned && owned.getName().startsWith("com.homeservice.") && types.add(owned)
				&& owned.isRecord()) {
			for (RecordComponent component : owned.getRecordComponents()) {
				collect(component.getGenericType(), types);
			}
		}
	}

	/** The OpenAPI document springdoc derives from the controllers, as served at /v3/api-docs. */
	private OpenApiContract implementedDocument() throws Exception {
		byte[] json = openApiResource.openapiJson(new MockHttpServletRequest(), "/v3/api-docs", Locale.ROOT);
		return OpenApiContract.of(JsonMapper.shared().readValue(json, new TypeReference<Map<String, Object>>() {
		}));
	}

}
