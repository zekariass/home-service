package com.homeservice.api.shared.storage;

/**
 * Decides whether a download URL may be issued for a file. Extension point: identity and access
 * (P0.12) supplies the real implementation by defining a bean of this type, which replaces the
 * default.
 * <p>
 * The default, used while no other bean exists, denies every {@link FileClassification#SENSITIVE}
 * and {@link FileClassification#CHILD_OR_ELDERLY} file, and allows a
 * {@link FileClassification#NORMAL} file only to a request acting as the file's owner.
 * Implementations must fail closed: when in doubt, return {@code false}.
 * <p>
 * Only the identity and access module (or this package's default) may define the bean;
 * {@code FileAccessPolicyBoundaryTests} fails the build otherwise, and the active policy is
 * logged at startup.
 */
@FunctionalInterface
public interface FileAccessPolicy {

	/**
	 * Whether {@code request} may receive a download URL for {@code file}. Only called for
	 * available files of the current market.
	 */
	boolean mayIssueDownloadUrl(StoredFile file, FileAccessRequest request);

}
