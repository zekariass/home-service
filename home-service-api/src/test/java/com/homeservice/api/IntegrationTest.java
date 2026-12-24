package com.homeservice.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.time.TestClockConfiguration;

/**
 * Marks a full integration test: the whole application on a random port, the {@code test}
 * profile, PostgreSQL with PostGIS and Redis from {@link TestcontainersConfiguration}, and
 * {@link TestClock} as the application's {@code Clock}, so tests can fix and advance time.
 * <p>
 * Every test class using exactly this annotation gets the same configuration, so Spring's test
 * context cache gives them one shared application context and one set of containers. Adding
 * {@code @MockitoBean}, {@code @TestPropertySource} or other context-changing annotations to a
 * test class creates a separate context (and new containers), so avoid them in integration tests.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({ TestcontainersConfiguration.class, TestClockConfiguration.class })
@ActiveProfiles("test")
public @interface IntegrationTest {

}
