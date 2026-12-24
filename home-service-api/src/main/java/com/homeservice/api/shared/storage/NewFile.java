package com.homeservice.api.shared.storage;

import java.util.Objects;

/**
 * What a module states about a file it wants to store. The file belongs to the current market
 * ({@code MarketScope}); the caller never names it. There is deliberately no file name: names
 * often contain personal data, and nothing about the stored object is derived from user input.
 *
 * @param owner the record the file belongs to
 * @param purpose what the file is for; sets the upload rules
 * @param classification how sensitive the content is; must be at least the purpose's minimum
 * @param declaredContentType the media type the client claims. It is only checked against the
 * type detected from the bytes: a mismatch is rejected as spoofing.
 */
public record NewFile(OwnerReference owner, FilePurpose purpose, FileClassification classification,
		String declaredContentType) {

	public NewFile {
		Objects.requireNonNull(owner, "owner");
		Objects.requireNonNull(purpose, "purpose");
		Objects.requireNonNull(classification, "classification");
		Objects.requireNonNull(declaredContentType, "declaredContentType");
	}

}
