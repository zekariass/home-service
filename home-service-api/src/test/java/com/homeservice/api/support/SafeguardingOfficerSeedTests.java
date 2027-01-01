package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Q1 fails closed: no migration grants the safeguarding officer's permission to any role, so no
 * meet-and-greet is approved, and no enhanced-tier visit assigned, until the owner appoints an
 * officer. Comments are ignored; any statement naming the permission fails the test. It fails by
 * design once the owner seeds an officer role: that change replaces this test with one for the
 * appointed role.
 */
class SafeguardingOfficerSeedTests {

	@Test
	void noMigrationGrantsTheOfficersPermission() throws IOException {
		Resource[] migrations = new PathMatchingResourcePatternResolver()
			.getResources("classpath*:db/migration/**/*.sql");
		assertThat(migrations).as("the migrations are on the classpath").isNotEmpty();
		List<String> granting = new ArrayList<>();
		for (Resource migration : migrations) {
			String statements;
			try (InputStream in = migration.getInputStream()) {
				statements = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("--[^\\n]*", "");
			}
			if (statements.contains(SafeguardingPermissions.APPROVE.code())) {
				granting.add(migration.getFilename());
			}
		}
		assertThat(granting).isEmpty();
	}

}
