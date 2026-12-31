package com.homeservice.api.training;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of certification awards, newest first, with the cursor of the next page. */
public record CertificationAwardPage(List<CertificationAwardView> items, @Nullable String nextCursor) {

	public CertificationAwardPage {
		items = List.copyOf(items);
	}

}
