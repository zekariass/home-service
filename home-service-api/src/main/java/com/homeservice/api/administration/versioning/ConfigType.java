package com.homeservice.api.administration.versioning;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A kind of versioned configuration, declared once by the module that owns it as a constant,
 * <b>registered as a Spring bean</b>, and passed to every {@link ConfigVersions} and
 * {@link ConfigPromotion} call:
 *
 * <pre>{@code
 * static final ConfigType CANCELLATION_POLICY = ConfigType
 *     .builder("policies.cancellation", 1)
 *     .validator(content -> CancellationPolicyValidator.problems(content))
 *     .build();
 *
 * @Bean
 * ConfigType cancellationPolicyConfigType() {
 *     return CANCELLATION_POLICY;
 * }
 * }</pre>
 *
 * <b>The registered bean is what counts.</b> At start-up the application refuses:
 * <ul>
 * <li>two types with the same name;</li>
 * <li>a name whose first part is not an application module;</li>
 * <li>a type whose {@code @Bean} method is not declared in that module's package, so
 * {@code catalogue} cannot register a {@code pricing.} type.</li>
 * </ul>
 * Every call looks the type up by name and uses the registered instance's approval rule and
 * validator. Passing a different instance with a registered name (for example one built ad hoc as
 * {@link PublishApproval#OPTIONAL}) fails with {@link UnknownConfigTypeException}. A call on a
 * version of another type fails with {@link ConfigVersionNotFoundException}.
 * <p>
 * <b>What is not enforced.</b> A module that has another module's registered constant can pass
 * it, and so act on that module's versions; Java cannot prevent it. Keep the constant out of the
 * module's published API, so the module boundary test refuses such a use, and offer other modules
 * the configuration through the owning module's own API.
 *
 * @param name the type's name, lower case with dots and hyphens and starting with the owning
 * module's name, for example {@code pricing.rule-set} or {@code catalogue.form}
 * @param schemaVersion the version of the content's format, starting at 1. Raise it when the
 * format changes incompatibly; every version keeps the schema version it was written with, so old
 * versions stay readable.
 * @param publishApproval whether publishing needs maker-checker approval
 * @param validator checks the content of a draft before it is saved and of a bundle before it is
 * imported
 */
public record ConfigType(String name, int schemaVersion, PublishApproval publishApproval,
		ConfigContentValidator validator) {

	private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*(\\.[a-z][a-z0-9]*(-[a-z0-9]+)*)+");

	public ConfigType {
		Objects.requireNonNull(name, "name");
		if (!NAME.matcher(name).matches()) {
			throw new IllegalArgumentException(
					"Config type name must be lower case, start with the owning module and use dots between parts, "
							+ "for example 'pricing.rule-set': " + name);
		}
		if (schemaVersion < 1) {
			throw new IllegalArgumentException("Config type schema version must be at least 1: " + schemaVersion);
		}
		Objects.requireNonNull(publishApproval, "publishApproval");
		Objects.requireNonNull(validator, "validator");
	}

	/** Starts a type that can be published without approval and accepts any JSON object. */
	public static Builder builder(String name, int schemaVersion) {
		return new Builder(name, schemaVersion);
	}

	/**
	 * Checks content against this type.
	 * @throws InvalidConfigContentException with every problem the validator found
	 */
	public void validate(ConfigContent content) {
		List<String> problems = List.copyOf(this.validator.problems(content));
		if (!problems.isEmpty()) {
			throw new InvalidConfigContentException(problems);
		}
	}

	/** Whether a draft of this type can be published directly, or needs maker-checker approval. */
	public enum PublishApproval {

		/**
		 * Publishing directly is allowed. The module can still send a draft for approval, for
		 * example when a pricing draft changes the result of a price test case (Design §5.6).
		 */
		OPTIONAL,

		/** Every version needs approval by a second staff member before it is published. */
		REQUIRED

	}

	/** Builds a {@link ConfigType}. */
	public static final class Builder {

		private final String name;

		private final int schemaVersion;

		private PublishApproval publishApproval = PublishApproval.OPTIONAL;

		private ConfigContentValidator validator = content -> List.of();

		private Builder(String name, int schemaVersion) {
			this.name = name;
			this.schemaVersion = schemaVersion;
		}

		public Builder publishApproval(PublishApproval publishApproval) {
			this.publishApproval = Objects.requireNonNull(publishApproval, "publishApproval");
			return this;
		}

		public Builder validator(ConfigContentValidator validator) {
			this.validator = Objects.requireNonNull(validator, "validator");
			return this;
		}

		public ConfigType build() {
			return new ConfigType(this.name, this.schemaVersion, this.publishApproval, this.validator);
		}

	}

}
