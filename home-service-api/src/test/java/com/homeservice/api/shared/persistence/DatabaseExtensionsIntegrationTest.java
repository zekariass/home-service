package com.homeservice.api.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;

/**
 * Proves that Flyway runs the shared module's migration from its own sub-folder and that PostGIS
 * works in the test database.
 */
@IntegrationTest
class DatabaseExtensionsIntegrationTest {

	@Autowired
	JdbcClient jdbc;

	@Test
	void flywayRunsMigrationsFromModuleSubFolders() {
		List<String> scripts = jdbc.sql("select script from flyway_schema_history where success").query(String.class)
			.list();

		assertThat(scripts).contains("shared/V20261223_0900__enable_extensions.sql");
	}

	@Test
	void postgisAndBtreeGistAreInstalled() {
		List<String> extensions = jdbc.sql("select extname from pg_extension").query(String.class).list();

		assertThat(extensions).contains("postgis", "btree_gist");
	}

	@Test
	void geographyDistanceIsInMetres() {
		// Meskel Square to the Bole International Airport terminal, Addis Ababa (WGS 84, lon/lat).
		Double metres = jdbc.sql("""
				select ST_Distance(
				  ST_SetSRID(ST_MakePoint(:fromLon, :fromLat), 4326)::geography,
				  ST_SetSRID(ST_MakePoint(:toLon, :toLat), 4326)::geography)
				""")
			.param("fromLon", 38.7613)
			.param("fromLat", 9.0105)
			.param("toLon", 38.7993)
			.param("toLat", 8.9779)
			.query(Double.class)
			.single();

		// 5519.06 m is the WGS 84 ellipsoid distance (Vincenty), computed independently. A 1 m
		// tolerance rules out degrees, planar geometry and the spherical approximation (5527.9 m).
		assertThat(metres).isCloseTo(5519.06, within(1.0));
	}

}
