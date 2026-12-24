package com.homeservice.api.shared.persistence;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a native query on a repository of a market-scoped entity that deliberately reads or
 * writes more than one market's rows, for example a platform-wide report. Native SQL bypasses
 * Hibernate's market scoping, so {@code NativeQueryScopingTests} fails the build for a native
 * query that neither takes a {@code UUID marketId} parameter (used as {@code :marketId} in the
 * SQL) nor carries this annotation. Reviewers read the reason.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface UnscopedQuery {

	/** Why this query must see more than the current market. */
	String reason();

}
