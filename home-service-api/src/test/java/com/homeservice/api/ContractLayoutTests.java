package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The contract keeps the layout of AGENTS.md section 3: one file per backend module under
 * {@code contracts/openapi/modules/}, and a root file that only lists every module path, so that
 * no module's operations are silently left out of the bundle, the mock server or the generated
 * clients.
 */
class ContractLayoutTests {

	private static final Path ROOT = OpenApiContract.ROOT;

	private static final Path MODULES = ROOT.resolveSibling("modules");

	@Test
	void everyModuleFileIsNamedAfterABackendModule() throws IOException {
		Set<String> modules = new TreeSet<>();
		ModularityTests.modules.stream().map(ApplicationModule::getIdentifier).forEach(id -> modules.add(id.toString()));

		assertThat(moduleFiles()).isNotEmpty().allSatisfy(file -> assertThat(file).endsWith(".yaml")
			.satisfies(name -> assertThat(modules).as("backend modules").contains(name.replaceFirst("\\.yaml$", ""))));
	}

	@Test
	void theRootFileListsExactlyTheModulesPaths() throws IOException {
		Map<String, String> declared = new TreeMap<>();
		Set<String> duplicates = new TreeSet<>();
		for (String file : moduleFiles()) {
			paths(MODULES.resolve(file)).keySet().forEach(path -> {
				String previous = declared.put(String.valueOf(path), file);
				if (previous != null) {
					duplicates.add(path + " (" + previous + " and " + file + ")");
				}
			});
		}
		assertThat(duplicates).as("Paths declared in more than one module file; each path belongs to one module")
			.isEmpty();
		Map<String, String> listed = new TreeMap<>();
		paths(ROOT).forEach((path, item) -> listed.put(String.valueOf(path), describe(item)));

		Map<String, String> expected = new TreeMap<>();
		declared.forEach((path, file) -> expected.put(path, "$ref " + file + " " + path));
		assertThat(listed)
			.as("Each path in the root file must be a single $ref to the same path in a module file. Missing "
					+ "lines look like this (JSON pointer: '/' is '~1', '{' and '}' are '%%7B' and '%%7D'):%n%s",
					suggestions(declared, listed))
			.isEqualTo(expected);
	}

	@Test
	void theContractVersionIsASemanticVersion() throws IOException {
		Object info = load(ROOT).get("info");
		assertThat(info).isInstanceOf(Map.class);
		// oasdiff's version-bump rule (scripts/check-contract.mjs) reads it as MAJOR.MINOR.PATCH.
		assertThat(String.valueOf(((Map<?, ?>) info).get("version"))).matches("\\d+\\.\\d+\\.\\d+");
	}

	/** "$ref <module file> <path>" for a path item that is only a reference into a module file. */
	private static String describe(Object item) {
		if (!(item instanceof Map<?, ?> map) || map.size() != 1 || !(map.get("$ref") instanceof String ref)) {
			return "not a single $ref: " + item;
		}
		String prefix = "./modules/";
		int hash = ref.indexOf("#/paths/");
		if (!ref.startsWith(prefix) || hash < 0) {
			return "not a reference to a module file's path: " + ref;
		}
		String pointer = URLDecoder.decode(ref.substring(hash + "#/paths/".length()), StandardCharsets.UTF_8);
		return "$ref " + ref.substring(prefix.length(), hash) + " " + pointer.replace("~1", "/").replace("~0", "~");
	}

	private static String suggestions(Map<String, String> declared, Map<String, String> listed) {
		StringBuilder lines = new StringBuilder();
		declared.forEach((path, file) -> {
			if (!listed.containsKey(path)) {
				String pointer = path.replace("~", "~0").replace("/", "~1").replace("{", "%7B").replace("}", "%7D");
				lines.append("  ").append(path).append(":\n    $ref: './modules/").append(file).append("#/paths/")
					.append(pointer).append("'\n");
			}
		});
		return lines.isEmpty() ? "(none missing)" : lines.toString();
	}

	private static Set<String> moduleFiles() throws IOException {
		try (Stream<Path> files = Files.list(MODULES)) {
			Set<String> names = new TreeSet<>();
			files.forEach(file -> names.add(file.getFileName().toString()));
			return names;
		}
	}

	private static Map<?, ?> paths(Path file) throws IOException {
		Object paths = load(file).get("paths");
		assertThat(paths).as("paths in " + file).isInstanceOf(Map.class);
		return (Map<?, ?>) paths;
	}

	private static Map<?, ?> load(Path file) throws IOException {
		Object document = new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file));
		assertThat(document).as(file.toString()).isInstanceOf(Map.class);
		return (Map<?, ?>) document;
	}

}
