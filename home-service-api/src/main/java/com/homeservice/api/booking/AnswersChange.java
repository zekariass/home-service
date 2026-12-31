package com.homeservice.api.booking;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.node.ObjectNode;

/**
 * Answers changed one by one: those in {@code set} are given or replaced, those in {@code remove}
 * are taken away, and the others are kept. A change to another form version than the stored one
 * moves the kept answers to it: those to questions the version no longer has are dropped, and the
 * rest are validated against it (Design §5.6; contract FormAnswersChange).
 */
public record AnswersChange(int formVersion, @Nullable ObjectNode set, List<String> remove) {

	public AnswersChange {
		set = (set != null) ? set.deepCopy() : null;
		remove = List.copyOf(Objects.requireNonNull(remove, "remove"));
	}

	/** The questions this change names. */
	public List<String> named() {
		java.util.ArrayList<String> named = new java.util.ArrayList<>(this.remove);
		if (this.set != null) {
			named.addAll(this.set.propertyNames());
		}
		return List.copyOf(named);
	}

	/** The answers after this change of {@code current} (taken as given to {@code formVersion}). */
	public ObjectNode applyTo(ObjectNode current) {
		ObjectNode result = current.deepCopy();
		if (this.set != null) {
			result.setAll(this.set.deepCopy());
		}
		this.remove.forEach(result::remove);
		return result;
	}

	/** Without the answers, which can be personal data. */
	@Override
	public String toString() {
		return "AnswersChange[formVersion=" + this.formVersion + ", removed=" + this.remove.size() + "]";
	}

}
