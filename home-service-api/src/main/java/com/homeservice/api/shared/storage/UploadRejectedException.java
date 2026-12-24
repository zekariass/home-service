package com.homeservice.api.shared.storage;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A file was refused. The message names only the reason code, never anything about the content,
 * so it is safe to log.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The file was rejected.")
public class UploadRejectedException extends RuntimeException {

	private final Reason reason;

	public UploadRejectedException(Reason reason) {
		super("Upload rejected: " + reason);
		this.reason = reason;
	}

	public Reason reason() {
		return this.reason;
	}

	/** Why a file was refused. */
	public enum Reason {

		/** The classification is lower than the purpose's minimum. */
		CLASSIFICATION_TOO_LOW,

		/** The declared content type is not allowed for the purpose. */
		CONTENT_TYPE_NOT_ALLOWED,

		/** The bytes are not one of the supported content types. */
		UNRECOGNISED_CONTENT,

		/** The bytes are a different type from the one declared. */
		CONTENT_TYPE_MISMATCH,

		/**
		 * The bytes carry something besides the declared format: data after the end of an image,
		 * an embedded archive, markup or script, or active PDF content.
		 */
		SUSPICIOUS_CONTENT,

		/** The file is empty. */
		EMPTY,

		/** The file is larger than the purpose allows. */
		TOO_LARGE,

		/** A presigned upload's size differs from the size declared for it. */
		SIZE_MISMATCH,

		/** A presigned upload was completed, but nothing was uploaded. */
		NOT_UPLOADED,

		/** The declared SHA-256 is not 64 hex digits. */
		INVALID_CHECKSUM,

		/** The uploaded content's SHA-256 differs from the one declared for it. */
		CHECKSUM_MISMATCH,

		/** A presigned upload was completed after its upload window; the file is purged. */
		UPLOAD_EXPIRED

	}

}
