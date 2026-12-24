package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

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

	private static List<String> differences(String implementedYaml) {
		Map<String, Object> implemented = new Yaml(new SafeConstructor(new LoaderOptions())).load(implementedYaml);
		return OpenApiSurface.differences(OpenApiSurface.of(OpenApiContract.load(EXTERNAL), path -> true, Set.of()),
				OpenApiSurface.of(OpenApiContract.of(implemented), path -> true, Set.of(), true));
	}

}
