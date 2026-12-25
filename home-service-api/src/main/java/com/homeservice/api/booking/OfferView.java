package com.homeservice.api.booking;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * An offer for a request, with its versions newest first (Design §15.7, "Offer (versions)"). At
 * most one version is an open DRAFT and at most one is SENT.
 *
 * @param id the offer's ID
 * @param reference its readable reference, for example {@code OF-8N2P-5T6V}
 * @param requestId the request it is for
 * @param customerId the request's customer
 * @param versions its versions, newest first (for a customer, only those they were sent)
 * @param createdAt when it was created
 * @param lockVersion its optimistic-lock version; every version transition changes it
 * @param now the time the view was read at, for {@link #acceptableVersion()}
 */
public record OfferView(UUID id, String reference, UUID requestId, UUID customerId, List<OfferVersionView> versions,
		Instant createdAt, long lockVersion, Instant now) {

	public OfferView {
		versions = List.copyOf(versions);
	}

	/** The highest version number listed, whatever its status. */
	public int latestVersion() {
		return this.versions.stream().mapToInt(OfferVersionView::number).max().orElseThrow();
	}

	/** The version the customer can accept or reject now, if any. */
	public Optional<Integer> acceptableVersion() {
		return this.versions.stream().filter(version -> version.acceptableAt(this.now)).map(OfferVersionView::number)
			.findFirst();
	}

	/** The open draft, if one is being prepared. */
	public Optional<Integer> draftVersion() {
		return this.versions.stream().filter(version -> version.status() == OfferStatus.DRAFT)
			.map(OfferVersionView::number).findFirst();
	}

	/** The version with this number, if listed. */
	public Optional<OfferVersionView> version(int number) {
		return this.versions.stream().filter(version -> version.number() == number).findFirst();
	}

}
