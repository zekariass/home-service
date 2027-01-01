package com.homeservice.api.markets;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A market's Market Pack, evaluated at {@code evaluatedAt} (markets.yaml, MARKET PACK).
 * {@code complete} when every AUTOMATIC item PASSED and every EVIDENCE item is RECORDED or
 * NOT_APPLICABLE. {@code fingerprint} is the SHA-256 that a go-live request records (GO-LIVE).
 */
public record MarketPackView(String marketCode, MarketStatus marketStatus, boolean complete, Instant evaluatedAt,
		String fingerprint, List<Item> items) {

	/** The failure of an item whose check does not exist yet (fail closed). */
	public static final String NOT_AVAILABLE_YET = "not_available_yet";

	public MarketPackView {
		items = List.copyOf(items);
	}

	/** The items that are not done, in pack order. */
	public List<MarketPackItem> itemsNotDone() {
		return this.items.stream().filter(item -> !item.done()).map(Item::code).toList();
	}

	public Summary summary() {
		int done = (int) this.items.stream().filter(Item::done).count();
		return new Summary(this.complete, done, this.items.size(), this.evaluatedAt);
	}

	public enum ItemStatus {

		PASSED, FAILED, MISSING, RECORDED, NOT_APPLICABLE

	}

	public record Item(MarketPackItem code, MarketPackItem.Kind kind, ItemStatus status, List<Failure> failures,
			@Nullable Evidence evidence) {

		public Item {
			failures = List.copyOf(failures);
		}

		public boolean done() {
			return this.status == ItemStatus.PASSED || this.status == ItemStatus.RECORDED
					|| this.status == ItemStatus.NOT_APPLICABLE;
		}

	}

	/** Why an AUTOMATIC item failed (markets.yaml AdminMarketPackFailure). Never personal data. */
	public record Failure(String code, @Nullable String section, @Nullable String language, @Nullable String subject,
			@Nullable Integer count) {

		public static Failure of(String code) {
			return new Failure(code, null, null, null, null);
		}

		public static Failure inSection(String code, String section, @Nullable String subject) {
			return new Failure(code, section, null, subject, null);
		}

		public static Failure about(String code, String subject) {
			return new Failure(code, null, null, subject, null);
		}

	}

	/** The evidence recorded for an EVIDENCE item. {@code lockVersion} is its record's version. */
	public record Evidence(ItemStatus outcome, String reference, @Nullable String note, UUID recordedBy,
			Instant recordedAt, long lockVersion) {

	}

	public record Summary(boolean complete, int itemsDone, int itemsTotal, Instant evaluatedAt) {

	}

}
