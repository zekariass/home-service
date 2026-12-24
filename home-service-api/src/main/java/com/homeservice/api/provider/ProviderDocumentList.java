package com.homeservice.api.provider;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** Documents, with the sections left out for the caller, and the next page's cursor if paged. */
public record ProviderDocumentList(List<ProviderDocumentView> items, @Nullable String nextCursor,
		List<WithheldSection> withheld) {
}
