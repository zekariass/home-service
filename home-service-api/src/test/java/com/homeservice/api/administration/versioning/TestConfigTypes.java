package com.homeservice.api.administration.versioning;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;

/**
 * The config types the versioning tests use, registered as beans the way an owning module
 * registers its own. Test-only configuration, found by component scanning of the test classpath
 * (in every application context the tests start).
 */
@Configuration(proxyBeanMethods = false)
public class TestConfigTypes {

	/** Can be published directly; its content needs a name. */
	public static final ConfigType POLICY = ConfigType.builder("administration.test-policy", 1)
		.validator(content -> content.tree().has("name") ? List.of() : List.of("name is required"))
		.build();

	/** Every version needs maker-checker approval. */
	public static final ConfigType APPROVED = ConfigType.builder("administration.test-approved", 1)
		.publishApproval(PublishApproval.REQUIRED)
		.build();

	/** Promoted between environments; its content needs rules. */
	public static final ConfigType RULES = ConfigType.builder("administration.test-promoted-rules", 1)
		.validator(content -> content.tree().has("rules") ? List.of() : List.of("rules are required"))
		.build();

	/** Another type, for bundles of the wrong type. */
	public static final ConfigType OTHER = ConfigType.builder("administration.test-other", 1).build();

	@Bean
	ConfigType testPolicyConfigType() {
		return POLICY;
	}

	@Bean
	ConfigType testApprovedConfigType() {
		return APPROVED;
	}

	@Bean
	ConfigType testPromotedRulesConfigType() {
		return RULES;
	}

	@Bean
	ConfigType testOtherConfigType() {
		return OTHER;
	}

}
