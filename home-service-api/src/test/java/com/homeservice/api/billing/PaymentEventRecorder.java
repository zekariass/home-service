package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Records the payment events finance and reconciliation listen to, synchronously inside the
 * publishing transaction, so tests can check that an outcome published its event. Test-only bean.
 */
@Component
public class PaymentEventRecorder {

	private final List<DuplicatePaymentCaptured> duplicates = new CopyOnWriteArrayList<>();

	private final List<PaymentAllocationRefused> refusedAllocations = new CopyOnWriteArrayList<>();

	private final List<PaymentAmountMismatch> mismatches = new CopyOnWriteArrayList<>();

	@EventListener
	void on(DuplicatePaymentCaptured event) {
		this.duplicates.add(event);
	}

	@EventListener
	void on(PaymentAllocationRefused event) {
		this.refusedAllocations.add(event);
	}

	@EventListener
	void on(PaymentAmountMismatch event) {
		this.mismatches.add(event);
	}

	public List<DuplicatePaymentCaptured> duplicatesOf(UUID intentId) {
		return this.duplicates.stream().filter(event -> event.intentId().equals(intentId)).toList();
	}

	public List<PaymentAllocationRefused> refusedAllocationsOf(UUID intentId) {
		return this.refusedAllocations.stream().filter(event -> event.intentId().equals(intentId)).toList();
	}

	public List<PaymentAmountMismatch> mismatchesOf(UUID attemptId) {
		return this.mismatches.stream().filter(event -> event.attemptId().equals(attemptId)).toList();
	}

}
