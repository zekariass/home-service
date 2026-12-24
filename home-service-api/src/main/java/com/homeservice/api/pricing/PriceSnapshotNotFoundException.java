package com.homeservice.api.pricing;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no price snapshot with this ID. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No price snapshot has this ID.")
public class PriceSnapshotNotFoundException extends RuntimeException {

	public PriceSnapshotNotFoundException(UUID snapshotId) {
		super("No price snapshot " + snapshotId);
	}

}
