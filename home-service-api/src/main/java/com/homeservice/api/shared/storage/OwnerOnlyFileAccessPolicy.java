package com.homeservice.api.shared.storage;

/**
 * The default {@link FileAccessPolicy} until identity and access (P0.12) provides permissions:
 * sensitive and child-or-elderly files are always denied, and a normal file is allowed only to a
 * request in the file's market acting as the file's owner. Fails closed: nobody, not even the
 * owner, gets a sensitive file through this policy.
 */
final class OwnerOnlyFileAccessPolicy implements FileAccessPolicy {

	@Override
	public boolean mayIssueDownloadUrl(StoredFile file, FileAccessRequest request) {
		return file.classification() == FileClassification.NORMAL && file.marketId().equals(request.marketId())
				&& file.owner().equals(request.actingAs());
	}

}
