package com.homeservice.api.ledger;

import java.util.Objects;

/**
 * An exported bank file (ledger.yaml, THE BANK FILE, EXPORT): it holds full account numbers and
 * names, so it is never stored, logged or audited; the audit log keeps its SHA-256.
 *
 * @param fileName the attachment's name, after the batch's reference
 * @param content the file, UTF-8 text
 * @param sha256 the SHA-256 of its UTF-8 bytes, in lower-case hex
 * @param batch the batch after the export
 */
public record BankFile(String fileName, String content, String sha256, PayoutBatchView batch) {

	public BankFile {
		Objects.requireNonNull(fileName, "fileName");
		Objects.requireNonNull(content, "content");
		Objects.requireNonNull(sha256, "sha256");
		Objects.requireNonNull(batch, "batch");
	}

	/** Never the content. */
	@Override
	public String toString() {
		return "BankFile[fileName=" + this.fileName + ", sha256=" + this.sha256 + "]";
	}

}
