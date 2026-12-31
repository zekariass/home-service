package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/**
 * The customer's side of the visit day (fulfilment.yaml, {@code getMyCheckInCode}; Design §6.5).
 */
@Service
public class CustomerVisitService {

	private final AgreementService agreements;

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final CheckInCodes codes;

	private final VisitSettings settings;

	private final Clock clock;

	CustomerVisitService(AgreementService agreements, VisitRepository visits, CheckInRepository checkIns,
			CheckInCodes codes, VisitSettings settings, Clock clock) {
		this.agreements = agreements;
		this.visits = visits;
		this.checkIns = checkIns;
		this.codes = codes;
		this.settings = settings;
		this.clock = clock;
	}

	/**
	 * The visit's check-in code and QR value, for the recipient customer only. Nobody else ever
	 * receives the code. The recipient is the customer account named on the agreement.
	 * <p>
	 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/46 (Q19): a gift's recipient
	 * without an account receives the code by SMS; booking does not record a recipient contact yet,
	 * so the recipient is always an account here.
	 * <p>
	 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/101 (customer.yaml, BUSINESS
	 * AGREEMENTS AFTER A MEMBER LEAVES, Q22): on a business agreement the code goes to the requester
	 * only while they are an ACTIVE REQUESTER of the account. That check
	 * ({@code customer.BusinessMemberships.requireRole}) comes with P1.X1/X3; until then a business
	 * agreement issues no code to anyone (404), failing closed.
	 * @param customerId the signed-in customer (their identity account ID)
	 * @throws OccurrenceNotFoundException if the occurrence is not one the customer pays for or
	 * receives, or belongs to a business agreement
	 * @throws AccessNotPermittedException for the payer who is not the recipient
	 * @throws FulfilmentStateConflictException before a provider is confirmed, after the visit's
	 * check-in, or once the occurrence is past EN_ROUTE
	 */
	@Transactional(readOnly = true)
	public CheckInCodeView checkInCode(UUID customerId, UUID occurrenceId) {
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		boolean recipient = agreement.recipientCustomerId().equals(customerId);
		if (agreement.businessAccountId() != null
				|| (!recipient && !agreement.payerCustomerId().equals(customerId))) {
			throw new OccurrenceNotFoundException(occurrenceId);
		}
		if (!recipient) {
			throw new AccessNotPermittedException();
		}
		if (occurrence.status() != OccurrenceStatus.PROVIDER_CONFIRMED
				&& occurrence.status() != OccurrenceStatus.EN_ROUTE) {
			throw new FulfilmentStateConflictException("no check-in code in " + occurrence.status());
		}
		VisitEntity visit = this.visits.findByOccurrenceId(occurrenceId)
			.orElseThrow(() -> new FulfilmentStateConflictException("no visit record"));
		if (this.checkIns.findByVisitId(visit.id()).isPresent()) {
			throw new FulfilmentStateConflictException("check-in recorded");
		}
		VisitSettings.Windows windows = this.settings.windows(occurrence);
		Instant now = this.clock.instant();
		Instant lockedUntil = visit.getCodeLockedUntil();
		byte[] seed = visit.codeSeed();
		return new CheckInCodeView(this.codes.code(seed), this.codes.qrValue(seed), windows.checkInOpensAt(),
				windows.checkInClosesAt(), (lockedUntil != null && lockedUntil.isAfter(now)) ? lockedUntil : null,
				visit.isCodeDisabled());
	}

}
