package com.homeservice.api.pricing;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Calculating a stored snapshot again from its stored versions did not give the stored price. A
 * snapshot is immutable and its price book version is identified by its content hash, so this
 * means the calculation itself changed: a change to the engine's behaviour needs a new price book
 * format version, never a silent difference.
 */
@ResponseStatus(code = HttpStatus.INTERNAL_SERVER_ERROR)
public class PriceSnapshotNotReproducibleException extends RuntimeException {

	private final UUID snapshotId;

	private final List<String> differences;

	public PriceSnapshotNotReproducibleException(UUID snapshotId, List<String> differences) {
		super("Snapshot " + snapshotId + " does not calculate again to its stored price: " + differences);
		this.snapshotId = snapshotId;
		this.differences = List.copyOf(differences);
	}

	public UUID snapshotId() {
		return snapshotId;
	}

	/** What differs, without amounts: for example {@code total} or {@code line 3 (vat)}. */
	public List<String> differences() {
		return differences;
	}

}
