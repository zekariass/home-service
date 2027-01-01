package com.homeservice.api.support;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.support.persistence.FirstVisitReviewEntity;
import com.homeservice.api.support.persistence.FirstVisitReviewRepository;
import com.homeservice.api.support.persistence.MeetAndGreetEntity;
import com.homeservice.api.support.persistence.MeetAndGreetRepository;

/**
 * The safeguarding queue (support.yaml {@code listAdminSafeguardingQueue}; Plan P1.S2): meet-and-greets
 * SCHEDULED past their end without an outcome, meet-and-greets AWAITING_APPROVAL, first-visit reviews
 * PENDING (overdue once past {@code dueBy}) and AWAITING_APPROVAL. Reviews whose latest finding is
 * CONCERNS come first (they hold the provider back from new enhanced-tier work, Q8), then overdue
 * items, then by due time, oldest first, then by ID. IDs, codes and times only. The open records are few (each is a
 * step a person is to take), so the queue is read whole and paged in memory. Works in the caller's
 * market scope.
 */
@Service
public class SafeguardingQueue {

	/**
	 * One piece of safeguarding work. {@code occurrenceId} only for a first-visit review, and
	 * {@code result} for one with a finding (the latest).
	 */
	public record Item(SafeguardingQueueItemKind kind, UUID recordId, UUID providerId, UUID customerId,
			String serviceCode, String categoryCode, @Nullable UUID occurrenceId, Instant dueAt, boolean overdue,
			@Nullable FirstVisitReviewResult result, long lockVersion) {

		boolean concerns() {
			return this.result == FirstVisitReviewResult.CONCERNS;
		}

	}

	/** A page of the queue, with the cursor of the next one when there is more. */
	public record Page(List<Item> items, @Nullable String nextCursor) {

	}

	private static final Comparator<Item> ORDER = Comparator.comparing((Item item) -> !item.concerns())
		.thenComparing((Item item) -> !item.overdue())
		.thenComparing(Item::dueAt)
		.thenComparing(Item::recordId);

	private final MeetAndGreetRepository meetAndGreets;

	private final FirstVisitReviewRepository reviews;

	private final Clock clock;

	SafeguardingQueue(MeetAndGreetRepository meetAndGreets, FirstVisitReviewRepository reviews, Clock clock) {
		this.meetAndGreets = meetAndGreets;
		this.reviews = reviews;
		this.clock = clock;
	}

	/** The queue, of the given kinds (every kind when empty). */
	@Transactional(readOnly = true)
	public Page list(Collection<SafeguardingQueueItemKind> kinds, @Nullable String cursor, int limit) {
		MarketScope.require();
		int offset = SafeguardingCursor.decode(cursor);
		Instant now = this.clock.instant();
		List<Item> items = new ArrayList<>();
		for (MeetAndGreetEntity found : this.meetAndGreets.findByStatusIn(
				List.of(MeetAndGreetStatus.SCHEDULED.name(), MeetAndGreetStatus.AWAITING_APPROVAL.name()))) {
			if (MeetAndGreetStatus.SCHEDULED.name().equals(found.getStatus())) {
				if (found.getScheduledEnd().isBefore(now)) {
					items.add(new Item(SafeguardingQueueItemKind.MEET_AND_GREET_OUTCOME_DUE, found.id(),
							found.getProviderId(), found.getCustomerId(), found.getServiceCode(),
							found.getCategoryCode(), null, found.getScheduledEnd(), true, null, found.getVersion()));
				}
			}
			else {
				items.add(new Item(SafeguardingQueueItemKind.MEET_AND_GREET_AWAITING_APPROVAL, found.id(),
						found.getProviderId(), found.getCustomerId(), found.getServiceCode(), found.getCategoryCode(),
						null, Objects.requireNonNull(found.getRecordedAt()), false, null, found.getVersion()));
			}
		}
		for (FirstVisitReviewEntity found : this.reviews.findByStatusIn(
				List.of(FirstVisitReviewStatus.PENDING.name(), FirstVisitReviewStatus.AWAITING_APPROVAL.name()))) {
			boolean pending = FirstVisitReviewStatus.PENDING.name().equals(found.getStatus());
			items.add(new Item(
					pending ? SafeguardingQueueItemKind.FIRST_VISIT_REVIEW_DUE
							: SafeguardingQueueItemKind.FIRST_VISIT_REVIEW_AWAITING_APPROVAL,
					found.id(), found.getProviderId(), found.getCustomerId(), found.getServiceCode(),
					found.getCategoryCode(), found.getOccurrenceId(),
					pending ? found.getDueBy() : Objects.requireNonNull(found.getRecordedAt()),
					pending && now.isAfter(found.getDueBy()),
					(found.getResult() == null) ? null : FirstVisitReviewResult.valueOf(found.getResult()),
					found.getVersion()));
		}
		List<Item> chosen = items.stream()
			.filter(item -> kinds.isEmpty() || kinds.contains(item.kind()))
			.sorted(ORDER)
			.toList();
		List<Item> page = chosen.stream().skip(offset).limit(limit).toList();
		return new Page(page, (chosen.size() > offset + limit) ? SafeguardingCursor.encode(offset + limit) : null);
	}

}
