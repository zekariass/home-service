package com.homeservice.api.administration.versioning;

import java.util.List;

/**
 * Checks the content of one {@link ConfigType}, for example that every pricing rule names a known
 * rule type and dimension. Supplied by the module that owns the type.
 */
@FunctionalInterface
public interface ConfigContentValidator {

	/**
	 * The problems found, in words an Admin user can act on (never secrets or personal data), or
	 * an empty list if the content is valid.
	 */
	List<String> problems(ConfigContent content);

}
