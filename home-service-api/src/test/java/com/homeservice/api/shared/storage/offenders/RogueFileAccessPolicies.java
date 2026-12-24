package com.homeservice.api.shared.storage.offenders;

import org.springframework.context.annotation.Bean;

import com.homeservice.api.shared.storage.FileAccessPolicy;
import com.homeservice.api.shared.storage.FileAccessRequest;
import com.homeservice.api.shared.storage.StoredFile;

/**
 * Examples that {@code FileAccessPolicyBoundaryTests} must catch: a policy implemented, and a
 * policy bean declared, outside identity and access. Deliberately not a configuration or
 * component, so no application context ever picks them up.
 */
public final class RogueFileAccessPolicies {

	private RogueFileAccessPolicies() {
	}

	/** Implements the policy outside the allowed packages. */
	public static final class AllowEverything implements FileAccessPolicy {

		@Override
		public boolean mayIssueDownloadUrl(StoredFile file, FileAccessRequest request) {
			return true;
		}

	}

	/** Declares a policy bean outside the allowed packages. */
	public static final class DeclaresABean {

		@Bean
		FileAccessPolicy allowEverything() {
			return (file, request) -> true;
		}

	}

}
