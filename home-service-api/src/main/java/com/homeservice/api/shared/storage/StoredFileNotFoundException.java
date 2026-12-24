package com.homeservice.api.shared.storage;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No file with this ID exists in the requested market, or it is not in the required status. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The file was not found.")
public class StoredFileNotFoundException extends RuntimeException {

	public StoredFileNotFoundException(UUID fileId) {
		super("Stored file not found: " + fileId);
	}

}
