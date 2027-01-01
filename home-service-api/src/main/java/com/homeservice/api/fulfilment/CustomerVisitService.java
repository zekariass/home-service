package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.AssignmentEndReason;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.StaffingNotFoundException;
import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.PhotoConsentEntity;
import com.homeservice.api.fulfilment.persistence.PhotoConsentRepository;
import com.homeservice.api.fulfilment.persistence.RatingRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/**
 * The customer's side of the visit day (fulfilment.yaml {@code getMyCheckInCode}, {@code getMyVisit},
 * {@code setMyCompletionPhotoConsent}, {@code confirmMyVisitCompletion}, {@code getMyVisitCompletion};
 * Design §6.1 steps 14 and 15, §6.5). The methods other than the code's read each published service
 * in its own transaction, so a refusal from one never marks another's for rollback.
 */
@Service
public class CustomerVisitService {

	/** The occurrence statuses after which nothing more happens on the visit day. */
	private static final Set<OccurrenceStatus> FINAL = Set.of(OccurrenceStatus.COMPLETED, OccurrenceStatus.MISSED,
			OccurrenceStatus.NO_ACCESS, OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED, OccurrenceStatus.CANCELLED);

	private final AgreementService agreements;

	private final VisitRepository visits;

	private final CheckInRepository checkIns;

	private final CheckInCodes codes;

	private final VisitSettings settings;

	private final VisitRecipients recipients;

	private final StaffingService staffing;

	private final PhotoConsentRepository consents;

	private final RatingRepository ratings;

	private final CatalogueService catalogue;

	private final Clock clock;

	private final TransactionTemplate transaction;

	private final TransactionTemplate outside;

	CustomerVisitService(AgreementService agreements, VisitRepository visits, CheckInRepository checkIns,
			CheckInCodes codes, VisitSettings settings, VisitRecipients recipients, StaffingService staffing,
			PhotoConsentRepository consents, RatingRepository ratings, CatalogueService catalogue, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.agreements = agreements;
		this.visits = visits;
		this.checkIns = checkIns;
		this.codes = codes;
		this.settings = settings;
		this.recipients = recipients;
		this.staffing = staffing;
		this.consents = consents;
		this.ratings = ratings;
		this.catalogue = catalogue;
		this.clock = clock;
		this.transaction = new TransactionTemplate(transactionManager);
		this.outside = new TransactionTemplate(transactionManager);
		this.outside.setReadOnly(true);
		this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * The visit's check-in code and QR value, for the recipient customer's account only
	 * ({@link VisitRecipients}). Nobody else ever receives the code, and a visit whose recipient has no
	 * account has none (Q19).
	 * <p>
	 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/101 (customer.yaml, BUSINESS
	 * AGREEMENTS AFTER A MEMBER LEAVES, Q22): on a business agreement the code goes to the requester
	 * only while they are an ACTIVE REQUESTER of the account. That check
	 * ({@code customer.BusinessMemberships.requireRole}) comes with P1.X1/X3; until then a business
	 * agreement issues no code to anyone (404), failing closed.
	 * @param customerId the signed-in customer (their identity account ID)
	 * @throws OccurrenceNotFoundException if the occurrence is not one the customer pays for or
	 * receives, or belongs to a business agreement
	 * @throws AccessNotPermittedException for the payer who is not the recipient, and for anyone when
	 * the recipient has no account (Q19)
	 * @throws FulfilmentStateConflictException before a provider is confirmed, after the visit's
	 * check-in, or once the occurrence is past EN_ROUTE
	 */
	@Transactional(readOnly = true)
	public CheckInCodeView checkInCode(UUID customerId, UUID occurrenceId) {
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		if (agreement.businessAccountId() != null || (!agreement.recipientCustomerId().equals(customerId)
				&& !agreement.payerCustomerId().equals(customerId))) {
			throw new OccurrenceNotFoundException(occurrenceId);
		}
		if (this.recipients.codeRecipient(agreement).filter(customerId::equals).isEmpty()) {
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

	/**
	 * One of the customer's visits ({@code getMyVisit}), for the payer or the recipient, from the
	 * moment the occurrence is generated.
	 * @throws OccurrenceNotFoundException if the occurrence is not one the customer pays for or
	 * receives, or belongs to a business agreement (Q22, failing closed as the code does)
	 */
	public CustomerVisitView visit(UUID customerId, UUID occurrenceId) {
		Party party = party(customerId, occurrenceId);
		OccurrenceView occurrence = party.occurrence();
		Optional<VisitEntity> visit = this.visits.findByOccurrenceId(occurrenceId);
		CustomerVisitView.CheckIn checkIn = visit.flatMap(found -> this.checkIns.findByVisitId(found.id()))
			.map(found -> new CustomerVisitView.CheckIn(found.getCheckedInAt(), found.getMethod()))
			.orElse(null);
		Instant completedAt = visit.map(VisitEntity::getCompletedAt).orElse(null);
		FulfilmentProperties.Market market = this.settings.current();
		boolean rated = this.ratings.findByOccurrenceId(occurrenceId).isPresent();
		Instant rateBy = (occurrence.status() == OccurrenceStatus.COMPLETED && completedAt != null)
				? completedAt.plus(market.ratingWindow()) : null;
		boolean canRate = party.rater() && rateBy != null && !rated && !this.clock.instant().isAfter(rateBy);
		return new CustomerVisitView(occurrenceId, occurrence.agreementId(), occurrence.status(), occurrence.startsAt(),
				occurrence.endsAt(), occurrence.timeZone(), providers(occurrenceId), checkIn,
				visit.map(VisitEntity::getStartedAt).orElse(null), completedAt,
				visit.map(VisitEntity::getCustomerConfirmedAt).orElse(null), consent(occurrenceId),
				new CustomerVisitView.RatingState(rated, canRate, rateBy, market.ratingAspects()));
	}

	/**
	 * Records whether completion photos may be taken in this visit ({@code setMyCompletionPhotoConsent};
	 * Q9). Only the recipient with an account grants; the payer of a gift can only refuse, and a
	 * refusal by either wins. Granting needs a service configured for completion photos by its current
	 * catalogue category ({@code completionPhotoServiceCategories}, Q9: cleaning), whose agreed tier
	 * and current catalogue tier are both on the allow-list ({@code completionPhotoRiskTierCodes}: fail-closed, so the
	 * enhanced-safeguarding tier and any unknown or renamed tier never have photos), and an occurrence
	 * that is not final. These are checked under the visit's and the consent's row locks, so a
	 * completion cannot slip in between. Refusing is always possible. Setting the same value again
	 * changes nothing.
	 * <p>
	 * Decided (Q9, docs/DECISION_REGISTER.md): photos for cleaning, with consent per visit, never for
	 * childcare or elderly care. Completion photo uploads are not implemented yet (P1.E1c Follow-ups:
	 * they bring the decided 30-day deletion and the complaint hold), so a withdrawal has no photos to
	 * delete.
	 * @return the effective consent
	 * @throws OccurrenceNotFoundException as {@link #visit}
	 * @throws AccessNotPermittedException for a payer of a gift who grants, and anyone who grants when
	 * the recipient has no account (Q19)
	 * @throws FulfilmentStateConflictException when granting for a service not configured for photos,
	 * of a tier not on the allow-list (recorded or current), no longer active, or for a final occurrence
	 * @throws OptimisticLockingFailureException when another request set the visit's consent at the same
	 * time (409 concurrent-change)
	 */
	public StaffVisitView.PhotoConsent setPhotoConsent(UUID customerId, UUID occurrenceId, boolean granted) {
		Party party = party(customerId, occurrenceId);
		if (granted && !party.recipient()) {
			throw new AccessNotPermittedException();
		}
		Instant now = this.clock.instant();
		PhotoConsentEntity consent;
		try {
			consent = VisitSteps.concurrent(() -> this.transaction.execute(status -> {
				// (V) when the visit is open: its completion changes the occurrence's status under it.
				this.visits.lockByOccurrenceId(occurrenceId);
				Optional<PhotoConsentEntity> existing = this.consents.lockByOccurrenceId(occurrenceId);
				if (granted) {
					// Under the locks and before any write.
					requireGrantable(occurrenceId);
				}
				PhotoConsentEntity row = existing
					.orElseGet(() -> this.consents.saveAndFlush(new PhotoConsentEntity(occurrenceId)));
				if (party.recipient()) {
					row.decideAsRecipient(granted, now);
				}
				else {
					row.refuseAsPayer(now);
				}
				return this.consents.saveAndFlush(row);
			}));
		}
		catch (DataIntegrityViolationException ex) {
			// The first decision of each of two requests at once: one consent row per occurrence.
			throw new OptimisticLockingFailureException("Another request set the visit's consent at the same time",
					ex);
		}
		return new StaffVisitView.PhotoConsent(consent.granted(), consent.decidedAt());
	}

	/**
	 * Refuses a grant unless the occurrence is not final and its agreed service is configured for
	 * completion photos, still active, and of an allowed tier both as agreed and as the catalogue has
	 * it now (fail-closed, {@link VisitSettings#completionPhotoTier}).
	 */
	private void requireGrantable(UUID occurrenceId) {
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		if (FINAL.contains(occurrence.status())) {
			throw new FulfilmentStateConflictException("no consent in " + occurrence.status());
		}
		AgreedServiceView service = this.agreements.agreedService(occurrence.agreementId())
			.orElseThrow(() -> new FulfilmentStateConflictException("no agreed service"));
		ServiceView current;
		try {
			current = this.catalogue.getActiveService(service.serviceCode());
		}
		catch (ServiceNotFoundException ex) {
			throw new FulfilmentStateConflictException("service no longer active");
		}
		if (!this.settings.current().completionPhotoServiceCategories().contains(current.categoryCode())) {
			throw new FulfilmentStateConflictException("service not configured for completion photos");
		}
		if (!this.settings.completionPhotoTier(service.riskTierCode(), current.riskTier().code())) {
			throw new FulfilmentStateConflictException("risk tier not allowed completion photos");
		}
	}

	/**
	 * The recipient's completion confirmation ({@code confirmMyVisitCompletion}; Q10), once; it changes
	 * no status, and confirming again returns the visit unchanged.
	 * @throws OccurrenceNotFoundException as {@link #visit}
	 * @throws AccessNotPermittedException for the payer of a gift, and anyone when the recipient has
	 * no account (Q19)
	 * @throws FulfilmentStateConflictException if the occurrence is not COMPLETED
	 */
	public CustomerVisitView confirmCompletion(UUID customerId, UUID occurrenceId) {
		Party party = party(customerId, occurrenceId);
		if (!party.recipient()) {
			throw new AccessNotPermittedException();
		}
		if (party.occurrence().status() != OccurrenceStatus.COMPLETED) {
			throw new FulfilmentStateConflictException("no confirmation in " + party.occurrence().status());
		}
		Instant now = this.clock.instant();
		VisitSteps.concurrent(() -> this.transaction.execute(status -> {
			VisitEntity visit = this.visits.lockByOccurrenceId(occurrenceId)
				.orElseThrow(() -> new FulfilmentStateConflictException("no visit record"));
			if (visit.getCompletedAt() == null) {
				throw new FulfilmentStateConflictException("visit not completed");
			}
			visit.confirmByCustomer(now);
			return this.visits.saveAndFlush(visit);
		}));
		return visit(customerId, occurrenceId);
	}

	/**
	 * A COMPLETED visit's report ({@code getMyVisitCompletion}), for the payer or the recipient.
	 * @throws OccurrenceNotFoundException as {@link #visit}
	 * @throws FulfilmentStateConflictException if the occurrence is not COMPLETED
	 */
	public CustomerVisitCompletionView completion(UUID customerId, UUID occurrenceId) {
		Party party = party(customerId, occurrenceId);
		if (party.occurrence().status() != OccurrenceStatus.COMPLETED) {
			throw new FulfilmentStateConflictException("no completion in " + party.occurrence().status());
		}
		VisitEntity visit = this.visits.findByOccurrenceId(occurrenceId)
			.filter(found -> found.getCompletedAt() != null)
			.orElseThrow(() -> new FulfilmentStateConflictException("visit not completed"));
		return new CustomerVisitCompletionView(occurrenceId, Objects.requireNonNull(visit.getCompletedAt()),
				visit.getNoteForCustomer(), visit.getCustomerConfirmedAt());
	}

	/**
	 * The occurrence for its payer or recipient, whether the customer is its recipient with an account,
	 * and whether they rate it (the recipient, or the payer of a gift to someone without an account, Q19).
	 */
	private record Party(OccurrenceView occurrence, boolean recipient, boolean rater) {
	}

	private Party party(UUID customerId, UUID occurrenceId) {
		return Objects.requireNonNull(this.outside.execute(status -> {
			OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
			AgreementView agreement = this.agreements.get(occurrence.agreementId());
			if (agreement.businessAccountId() != null || (!agreement.recipientCustomerId().equals(customerId)
					&& !agreement.payerCustomerId().equals(customerId))) {
				throw new OccurrenceNotFoundException(occurrenceId);
			}
			return new Party(occurrence, this.recipients.codeRecipient(agreement).filter(customerId::equals).isPresent(),
					this.recipients.rater(agreement).filter(customerId::equals).isPresent());
		}));
	}

	private StaffVisitView.PhotoConsent consent(UUID occurrenceId) {
		return this.consents.findByOccurrenceId(occurrenceId)
			.map(found -> new StaffVisitView.PhotoConsent(found.granted(), found.decidedAt()))
			.orElse(StaffVisitView.PhotoConsent.NONE);
	}

	/**
	 * The providers who are or were assigned (ACCEPTED, or released because the occurrence ended),
	 * lead first, through assignment's published staffing read in a transaction of its own.
	 */
	private List<CustomerVisitView.Provider> providers(UUID occurrenceId) {
		return Objects.requireNonNull(this.outside.execute(status -> {
			StaffingView view;
			try {
				view = this.staffing.get(occurrenceId);
			}
			catch (OccurrenceNotFoundException | StaffingNotFoundException ex) {
				status.setRollbackOnly();
				return List.<CustomerVisitView.Provider>of();
			}
			List<CustomerVisitView.Provider> providers = new ArrayList<>();
			for (StaffingView.Slot slot : view.slots()) {
				List<StaffingView.Summary> candidates = new ArrayList<>();
				if (slot.current() != null) {
					candidates.add(slot.current());
				}
				candidates.addAll(slot.past());
				candidates.stream()
					.filter(summary -> summary.status() == AssignmentStatus.ACCEPTED
							|| (summary.status() == AssignmentStatus.RELEASED
									&& summary.endReason() == AssignmentEndReason.OCCURRENCE_ENDED))
					.findFirst()
					.ifPresent(summary -> providers.add(new CustomerVisitView.Provider(summary.displayName(), slot.role())));
			}
			providers.sort(Comparator.comparing((CustomerVisitView.Provider provider) -> provider.role() != AssignmentRole.LEAD));
			return providers;
		}));
	}

}
