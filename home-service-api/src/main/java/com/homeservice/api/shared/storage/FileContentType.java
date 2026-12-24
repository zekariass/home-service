package com.homeservice.api.shared.storage;

import java.util.Arrays;
import java.util.Optional;

/**
 * The content types the storage accepts at all. Which of them a purpose allows is configured per
 * purpose. A type is only ever assigned by detecting it from the file's bytes.
 */
public enum FileContentType {

	JPEG("image/jpeg", "jpg"),

	PNG("image/png", "png"),

	PDF("application/pdf", "pdf");

	private final String mediaType;

	private final String extension;

	FileContentType(String mediaType, String extension) {
		this.mediaType = mediaType;
		this.extension = extension;
	}

	/** The IANA media type, for example {@code image/jpeg}. */
	public String mediaType() {
		return this.mediaType;
	}

	/** The file extension used in download file names, for example {@code jpg}. */
	public String extension() {
		return this.extension;
	}

	/** The type with this media type (case-insensitive, parameters ignored), if supported. */
	public static Optional<FileContentType> fromMediaType(String mediaType) {
		String bare = mediaType.split(";", 2)[0].trim();
		return Arrays.stream(values()).filter(type -> type.mediaType.equalsIgnoreCase(bare)).findFirst();
	}

}
