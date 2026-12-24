package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * {@link OpenApiSurface} on its own, without springdoc: the implemented side is a small document
 * written as springdoc would derive it. {@code ContractCheckTests} covers the comparison against a
 * real controller.
 */
class OpenApiSurfaceTests {

	private static final Path EXTERNAL = Path.of("src", "test", "resources", "contract-check", "external", "openapi",
			"openapi.yaml");

	private static final String SCHEMA = "external JSON Schema (../schemas/definition.schema.json#)";

	@Test
	void anExternalJsonSchemaIsComparedOnlyForPresenceNotForItsShape() {
		// springdoc describes a JsonNode as any value, or as whatever shape it guesses: neither is compared.
		assertThat(differences("""
				openapi: 3.1.1
				info: {title: implemented, version: 0.0.0}
				paths:
				  /fixture/documents/{id}:
				    get:
				      responses:
				        '200':
				          content:
				            application/json:
				              schema:
				                type: object
				                properties:
				                  id: {type: string, format: uuid}
				                  definition: {}
				                  previous:
				                    type: [object, 'null']
				                    properties:
				                      questions: {type: string}
				    put:
				      requestBody:
				        content:
				          application/json:
				            schema:
				              type: object
				              properties:
				                definition:
				                  type: object
				                  properties:
				                    anything: {type: integer}
				      responses:
				        '204': {}
				""")).isEmpty();
	}

	@Test
	void anExternalJsonSchemaThatIsMissingOrNotGuaranteedAsInTheContractIsReported() {
		assertThat(differences("""
				openapi: 3.1.1
				info: {title: implemented, version: 0.0.0}
				paths:
				  /fixture/documents/{id}:
				    get:
				      responses:
				        '200':
				          content:
				            application/json:
				              schema:
				                type: object
				                properties:
				                  id: {type: string, format: uuid}
				                  previous: {type: object}
				    put:
				      requestBody:
				        content:
				          application/json:
				            schema:
				              type: object
				              properties:
				                other: {type: string}
				      responses:
				        '204': {}
				""")).containsExactlyInAnyOrder(
				"GET /fixture/documents/{id}: response 200 $.definition is in the contract (" + SCHEMA
						+ "), but not implemented",
				"GET /fixture/documents/{id}: response 200 $.previous is " + SCHEMA
						+ ", may be null or missing in the contract, but object in the implementation",
				"PUT /fixture/documents/{id}: request $.definition is in the contract (" + SCHEMA
						+ "), but not implemented",
				"PUT /fixture/documents/{id}: request $.other is implemented (string), but not in the contract");
	}

	/** Lists and gets widgets; the contract plans the get, so the planned tests vary only the code. */
	private static final String PLANNED_CONTRACT = """
			openapi: 3.1.1
			info: {title: contract, version: 0.0.0}
			paths:
			  /fixture/widgets:
			    get:
			      responses:
			        '200':
			          content:
			            application/json:
			              schema: {type: object, required: [name], properties: {name: {type: string}}}
			  /fixture/widgets/{id}:
			    get:
			      x-implementation: planned
			      responses:
			        '200':
			          content:
			            application/json:
			              schema: {type: object, required: [name], properties: {name: {type: string}}}
			""";

	private static final String LIST_IMPLEMENTED = """
			openapi: 3.1.1
			info: {title: implemented, version: 0.0.0}
			paths:
			  /fixture/widgets:
			    get:
			      responses:
			        '200':
			          content:
			            application/json:
			              schema: {type: object, properties: {name: {type: string}}}
			""";

	@Test
	void aPlannedOperationThatIsNotImplementedIsNoDifference() {
		OpenApiSurface contract = surface(PLANNED_CONTRACT, false);

		assertThat(contract.planned()).containsExactly("GET /fixture/widgets/{id}");
		assertThat(OpenApiSurface.differences(contract, surface(LIST_IMPLEMENTED, true))).isEmpty();
	}

	@Test
	void aPlannedOperationThatIsImplementedIsReportedSoThatTheMarkerIsRemoved() {
		String implemented = LIST_IMPLEMENTED + """
				  /fixture/widgets/{id}:
				    get:
				      responses:
				        '200':
				          content:
				            application/json:
				              schema: {type: object, properties: {name: {type: integer}}}
				""";

		// The marker is reported, and the operation's facts are compared as for any other.
		assertThat(OpenApiSurface.differences(surface(PLANNED_CONTRACT, false), surface(implemented, true)))
			.containsExactly(
					"GET /fixture/widgets/{id}: implemented, but marked x-implementation: planned in the contract "
							+ "(remove the marker)",
					"GET /fixture/widgets/{id}: response 200 $.name is string in the contract, but integer in the "
							+ "implementation");
	}

	@Test
	void anOperationThatIsNotPlannedMustBeImplemented() {
		String contract = PLANNED_CONTRACT.replace("      x-implementation: planned\n", "");

		assertThat(OpenApiSurface.differences(surface(contract, false), surface(LIST_IMPLEMENTED, true)))
			.containsExactly("GET /fixture/widgets/{id}: in the contract, but not implemented");
	}

	@Test
	void plannedIsTheMarkersOnlyValue() {
		String contract = PLANNED_CONTRACT.replace("x-implementation: planned", "x-implementation: done");

		assertThatIllegalArgumentException().isThrownBy(() -> surface(contract, false))
			.withMessageContaining("x-implementation is 'done'")
			.withMessageContaining("its only value is planned");
	}

	@Test
	void theContractListsItsPlannedOperations() {
		assertThat(OpenApiContract.of(yaml(PLANNED_CONTRACT)).plannedOperations())
			.containsExactly("GET /fixture/widgets/{id}");
	}

	private static OpenApiSurface surface(String document, boolean documentNullMarked) {
		return OpenApiSurface.of(OpenApiContract.of(yaml(document)), path -> true, Set.of(), documentNullMarked);
	}

	private static Map<String, Object> yaml(String document) {
		return new Yaml(new SafeConstructor(new LoaderOptions())).load(document);
	}

	private static List<String> differences(String implementedYaml) {
		Map<String, Object> implemented = yaml(implementedYaml);
		return OpenApiSurface.differences(OpenApiSurface.of(OpenApiContract.load(EXTERNAL), path -> true, Set.of()),
				OpenApiSurface.of(OpenApiContract.of(implemented), path -> true, Set.of(), true));
	}

}
