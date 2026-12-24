package com.homeservice.api.administration;

import org.jspecify.annotations.Nullable;

/**
 * The result of {@link AuditLog#verifyChain}: whether one hash chain is intact, and if not, the
 * first problem found.
 *
 * @param chainKey the chain checked
 * @param entriesChecked how many entries were read
 * @param headHash the hash of the chain's last entry, if it has any; storing it outside the
 * database lets a later check detect that entries were removed from the end
 * @param problem the first problem found, or {@code null} if the chain is intact
 */
public record AuditChainVerification(String chainKey, long entriesChecked, @Nullable String headHash,
		@Nullable Problem problem) {

	public boolean valid() {
		return this.problem == null;
	}

	/**
	 * The anchor to store outside the database for later checks: the last entry's position and
	 * hash, if the chain is intact and not empty; otherwise {@code null}.
	 */
	public @Nullable AuditChainAnchor anchor() {
		return (valid() && this.headHash != null) ? new AuditChainAnchor(this.entriesChecked, this.headHash) : null;
	}

	/**
	 * What is wrong with the chain, and where.
	 *
	 * @param sequence the position in the chain where the problem was found
	 * @param kind the kind of problem
	 * @param description a description for the auditor
	 */
	public record Problem(long sequence, Kind kind, String description) {

	}

	public enum Kind {

		/** An entry is missing: the sequence numbers have a gap, so an entry was deleted. */
		MISSING_ENTRY,

		/** An entry's previous hash differs from the previous entry's hash. */
		BROKEN_LINK,

		/** An entry's stored hash differs from the hash of its content, so it was modified. */
		CONTENT_MODIFIED,

		/** The chain ends before the expected anchor's entry: entries were removed from its end. */
		TRUNCATED,

		/**
		 * The entry at the expected anchor's position has a different hash: the chain was rewritten
		 * (and re-hashed) up to that entry.
		 */
		ANCHOR_MISMATCH

	}

}
