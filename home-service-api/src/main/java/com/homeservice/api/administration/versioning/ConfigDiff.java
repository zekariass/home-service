package com.homeservice.api.administration.versioning;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/**
 * What changed between two contents of the same configuration, as a list of changes at JSON
 * Pointer paths (RFC 6901), in path order: readable in Admin, and stable, so the same two
 * contents always give the same diff.
 * <p>
 * Objects are compared property by property and arrays element by element (by position), so
 * inserting an element at the front of an array shows as a change of every later element.
 *
 * @param changes every change, in path order; empty when the contents are identical
 */
public record ConfigDiff(List<Change> changes) {

	public ConfigDiff {
		changes = List.copyOf(changes);
	}

	/**
	 * The diff from {@code before} to {@code after}. With no {@code before} (nothing to compare
	 * against yet), every top-level property of {@code after} is added.
	 */
	public static ConfigDiff between(@Nullable ConfigContent before, ConfigContent after) {
		Objects.requireNonNull(after, "after");
		JsonNode from = (before != null) ? before.tree() : ConfigContent.readTree("{}");
		List<Change> changes = new ArrayList<>();
		compare("", from, after.tree(), changes);
		return new ConfigDiff(changes);
	}

	/** Whether the two contents are identical. */
	public boolean identical() {
		return this.changes.isEmpty();
	}

	/**
	 * The diff as text, one line per change: {@code + path: value} for an addition,
	 * {@code - path: value} for a removal and {@code ~ path: old -> new} for a change.
	 */
	public String describe() {
		if (identical()) {
			return "(no changes)";
		}
		StringBuilder text = new StringBuilder();
		for (Change change : this.changes) {
			switch (change.kind()) {
				case ADDED -> text.append("+ ").append(change.path()).append(": ").append(change.after());
				case REMOVED -> text.append("- ").append(change.path()).append(": ").append(change.before());
				case CHANGED -> text.append("~ ")
					.append(change.path())
					.append(": ")
					.append(change.before())
					.append(" -> ")
					.append(change.after());
			}
			text.append('\n');
		}
		return text.toString();
	}

	private static void compare(String path, JsonNode before, JsonNode after, List<Change> changes) {
		String beforeText = ConfigContent.canonical(before);
		String afterText = ConfigContent.canonical(after);
		if (beforeText.equals(afterText)) {
			return;
		}
		if (before.isObject() && after.isObject()) {
			TreeSet<String> names = new TreeSet<>(before.propertyNames());
			names.addAll(after.propertyNames());
			for (String name : names) {
				String childPath = path + "/" + escape(name);
				JsonNode beforeChild = before.get(name);
				JsonNode afterChild = after.get(name);
				if (beforeChild == null && afterChild != null) {
					changes.add(new Change(childPath, Kind.ADDED, null, ConfigContent.canonical(afterChild)));
				}
				else if (afterChild == null && beforeChild != null) {
					changes.add(new Change(childPath, Kind.REMOVED, ConfigContent.canonical(beforeChild), null));
				}
				else if (beforeChild != null && afterChild != null) {
					compare(childPath, beforeChild, afterChild, changes);
				}
			}
		}
		else if (before.isArray() && after.isArray()) {
			int size = Math.max(before.size(), after.size());
			for (int i = 0; i < size; i++) {
				String childPath = path + "/" + i;
				if (i >= before.size()) {
					changes.add(new Change(childPath, Kind.ADDED, null, ConfigContent.canonical(after.get(i))));
				}
				else if (i >= after.size()) {
					changes.add(new Change(childPath, Kind.REMOVED, ConfigContent.canonical(before.get(i)), null));
				}
				else {
					compare(childPath, before.get(i), after.get(i), changes);
				}
			}
		}
		else {
			changes.add(new Change(path, Kind.CHANGED, beforeText, afterText));
		}
	}

	/** JSON Pointer escaping: {@code ~} as {@code ~0} and {@code /} as {@code ~1}. */
	private static String escape(String name) {
		return name.replace("~", "~0").replace("/", "~1");
	}

	/** The kind of a change. */
	public enum Kind {

		/** The path exists only in the newer content. */
		ADDED,

		/** The path exists only in the older content. */
		REMOVED,

		/** The path holds a different value. */
		CHANGED

	}

	/**
	 * One change.
	 *
	 * @param path the JSON Pointer of the changed value, for example {@code /rules/0/amount}
	 * @param kind what happened to it
	 * @param before the old value as canonical JSON, or {@code null} if it was added
	 * @param after the new value as canonical JSON, or {@code null} if it was removed
	 */
	public record Change(String path, Kind kind, @Nullable String before, @Nullable String after) {

		public Change {
			Objects.requireNonNull(path, "path");
			Objects.requireNonNull(kind, "kind");
		}

	}

}
