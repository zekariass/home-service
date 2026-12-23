package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.Properties;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.shared.web.CorrelationIdFilter;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the logging set-up of each profile in application.yaml: JSON with the correlation ID as
 * a field in staging and prod, human-readable lines with the correlation ID locally and in tests.
 * Each case starts a bare Spring application (no auto-configuration, no database) with the
 * profile, so only the logging configuration is exercised.
 */
@ExtendWith(OutputCaptureExtension.class)
class LoggingConfigurationTests {

	@ParameterizedTest
	@ValueSource(strings = { "staging", "prod" })
	void stagingAndProdLogJsonWithTheCorrelationId(String profile, CapturedOutput output) {
		logWithCorrelationId(profile, "json-" + profile);

		String line = lineContaining(output, "logging-check-" + profile);
		Map<String, Object> json = JsonMapper.shared().readValue(line, new TypeReference<>() { });
		assertThat(json).containsEntry("message", "logging-check-" + profile)
			.containsEntry(CorrelationIdFilter.MDC_KEY, "json-" + profile)
			.containsKey("@timestamp");
		assertThat(json).extractingByKey("service")
			.asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsEntry("name", "home-service-api");
	}

	@ParameterizedTest
	@ValueSource(strings = { "local", "test" })
	void localAndTestLogHumanReadableLinesWithTheCorrelationId(String profile, CapturedOutput output) {
		logWithCorrelationId(profile, "text-" + profile);

		String line = lineContaining(output, "logging-check-" + profile);
		assertThat(line).doesNotStartWith("{").contains("[text-" + profile + "]");
	}

	private final Properties systemProperties = new Properties();

	@BeforeEach
	void saveSystemProperties() {
		systemProperties.putAll(System.getProperties());
	}

	/**
	 * Each case re-initialises the JVM-wide logging system, and Spring Boot passes logging settings
	 * (such as the structured format) to it through system properties. Restore both, so later tests
	 * in the same JVM log as the test profile does, whatever order the cases run in.
	 */
	@AfterEach
	void restoreTestLogging() {
		System.getProperties().keySet().removeIf(key -> !systemProperties.containsKey(key));
		System.getProperties().putAll(systemProperties);
		start("test").close();
	}

	private static void logWithCorrelationId(String profile, String correlationId) {
		try (ConfigurableApplicationContext context = start(profile)) {
			MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
			LoggerFactory.getLogger(LoggingConfigurationTests.class).info("logging-check-{}", profile);
		}
		finally {
			MDC.remove(CorrelationIdFilter.MDC_KEY);
		}
	}

	private static ConfigurableApplicationContext start(String profile) {
		return new SpringApplicationBuilder(EmptyConfiguration.class).profiles(profile)
			.web(WebApplicationType.NONE)
			.bannerMode(Banner.Mode.OFF)
			.run();
	}

	private static String lineContaining(CapturedOutput output, String text) {
		return Arrays.stream(output.getOut().split("\\R"))
			.filter(line -> line.contains(text))
			.findFirst()
			.orElseThrow(() -> new AssertionError("No log line contains " + text + " in:\n" + output.getOut()));
	}

	@Configuration(proxyBeanMethods = false)
	static class EmptyConfiguration {

	}

}
