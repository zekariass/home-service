package com.homeservice.api.shared.storage;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The access policy refused a download URL for this file. */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "Access to the file is not allowed.")
public class FileAccessDeniedException extends RuntimeException {

	public FileAccessDeniedException(UUID fileId) {
		super("Download URL refused by the file access policy for file " + fileId);
	}

}
