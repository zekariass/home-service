package com.homeservice.api.administration.versioning;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * What importing a {@link ConfigBundle} would change in this environment: the readable diff an
 * approver reviews (Design §5.6).
 *
 * @param bundle the bundle
 * @param compareWith the version the diff starts from: the latest published version of the key
 * here (scheduled ones included), or {@code null} if the key has none yet
 * @param diff the changes from {@code compareWith} to the bundle's content
 */
public record ConfigImportPreview(ConfigBundle bundle, @Nullable ConfigVersion compareWith, ConfigDiff diff) {

	public ConfigImportPreview {
		Objects.requireNonNull(bundle, "bundle");
		Objects.requireNonNull(diff, "diff");
	}

	/** Whether the bundle's content is identical to the latest published version here. */
	public boolean unchanged() {
		return this.compareWith != null && this.diff.identical();
	}

}
