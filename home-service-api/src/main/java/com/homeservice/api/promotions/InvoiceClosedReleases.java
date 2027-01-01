package com.homeservice.api.promotions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceStatusChanged;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Releases the held discounts of an invoice that stops taking discounts (promotions.yaml WHERE A
 * DISCOUNT APPEARS: credited in full, paid or partly paid another way, voided, written off):
 * HELD -invalidate-> RELEASED, {@code INVOICE_CLOSED}, giving the uses back; and, for a voided
 * invoice (never paid), restores its applied discounts ({@link DiscountRestores}, Q12). Runs after
 * billing's commit, in the event's market, once per event. Starts at LOCK ORDER step 3.
 */
@Component
class InvoiceClosedReleases {

	static final String CONSUMER = "promotions.invoice-closed-releases";

	private final InvoiceDiscountRepository discounts;

	private final PromotionCounters counters;

	private final DiscountReleases releases;

	private final DiscountRestores restores;

	private final PromotionRecords records;

	private final ProcessedEvents processed;

	InvoiceClosedReleases(InvoiceDiscountRepository discounts, PromotionCounters counters, DiscountReleases releases,
			DiscountRestores restores, PromotionRecords records, ProcessedEvents processed) {
		this.discounts = discounts;
		this.counters = counters;
		this.releases = releases;
		this.restores = restores;
		this.records = records;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(InvoiceStatusChanged event) {
		if (DiscountChecks.DISCOUNTABLE.contains(event.to())) {
			return;
		}
		this.processed.processOnce(CONSUMER, event, () -> {
			List<UUID> held = this.discounts.findIdsByInvoiceIdAndStatus(event.invoiceId(), InvoiceDiscountStatus.HELD);
			List<UUID> applied = (event.to() == InvoiceStatus.VOID)
					? this.discounts.findIdsByInvoiceIdAndStatus(event.invoiceId(), InvoiceDiscountStatus.APPLIED)
					: List.of();
			if (held.isEmpty() && applied.isEmpty()) {
				return;
			}
			InvoiceDiscountEntity first = this.discounts.findById(held.isEmpty() ? applied.getFirst() : held.getFirst())
				.orElseThrow();
			this.counters.lockCreditAccount(first.getPayerCustomerId(), first.getAmount().currency(), this.records.now());
			// Step 4 for both the release and the restore, before either locks a discount (step 5).
			List<UUID> all = new ArrayList<>(held);
			all.addAll(applied);
			this.discounts.findAllById(all)
				.stream()
				.filter(discount -> discount.getPromotionId() != null)
				.sorted(Comparator.comparing((InvoiceDiscountEntity discount) -> discount.getPromotionId())
					.thenComparing(InvoiceDiscountEntity::getPayerCustomerId))
				.forEach(discount -> this.counters.lockUses(Objects.requireNonNull(discount.getPromotionId()),
						discount.getPayerCustomerId()));
			this.releases.release(held, DiscountReleaseReason.INVOICE_CLOSED, InvoiceDiscountLifecycle.Event.INVALIDATE,
					PromotionRecords.system());
			if (!applied.isEmpty()) {
				this.restores.restoreVoided(event.invoiceId());
			}
		});
	}

}
