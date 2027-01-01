package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.assignment.AssignmentEndReason;
import com.homeservice.api.assignment.AssignmentNotFoundException;
import com.homeservice.api.assignment.AssignmentService;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.AssignmentView;
import com.homeservice.api.assignment.StaffingNotFoundException;
import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.ledger.payrules.InvalidPayBookException;
import com.homeservice.api.ledger.payrules.NoApplicablePayRuleException;
import com.homeservice.api.ledger.payrules.PayBookVersion;
import com.homeservice.api.ledger.payrules.PayBookVersionNotUsableException;
import com.homeservice.api.ledger.payrules.PayFacts;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;

/**
 * The provider's late-cancellation share of each assignment of a cancelled occurrence, from the
 * pay rules (Design §7.5: "when a customer cancels or denies access late, the provider receives a
 * configured share of their pay"; ledger pay book, {@code LATE_CANCELLATION_SHARE}). Nothing here
 * holds a share, a rate or a rounding rule: the pay book version the assignment stored when it was
 * made decides them ({@link PayRuleService#evaluate(PayBookVersion, PayFacts)} with
 * {@link PayOutcome#LATE_CANCELLED}, for the scheduled period).
 * <p>
 * <b>Who is owed.</b> Every assignment that was ACCEPTED on the occurrence when it was skipped or
 * rescheduled: ACCEPTED still, or RELEASED because the occurrence ended or moved, at or after the
 * change request's decision (a provider released by an earlier change, or replaced, is not). The pay book's
 * conditions (job type, skill, certification level) decide what each one is paid, so a pay book can
 * pay helpers differently or not at all.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open questions 6 and 16;
 * fulfilment.yaml Q8): Design §7.5 says "the provider" and does not say whether helpers of a team
 * are owed a share too. Placeholder: every ACCEPTED assignment, each by its own pay book version and
 * conditions.
 * <p>
 * OPEN-QUESTION (assignment, Follow-ups of P1.E1b): the assignment stores the pay book version and
 * hash it was priced with, but not the skill and certification level it used. Placeholder: the
 * slot's skill, or the provider's only skill of the service's category, and the provider's current
 * certification level for it, as the assignment worked them out; when the skill cannot be worked
 * out the share is recorded as {@link Outcome#PAY_FACTS_UNKNOWN} and nothing is paid (fail closed).
 * P1.F1 needs the same facts for completed work.
 * <p>
 * <b>Transactions.</b> {@link #shares} reads outside the caller's transaction (each published read
 * in its own): a refusal of the pay rules (no share rule, a pay book that cannot be used) is an
 * exception of a transactional service, which would otherwise mark the caller's transaction,
 * with the customer's fee invoice, for rollback. What it reads was committed before the event.
 */
@Component
class LateCancellationPay {

	/** Why a share was not paid, or that it can be. */
	enum Outcome {

		PAYABLE, NO_SHARE_RULE, ZERO_SHARE, PAY_FACTS_UNKNOWN, PAY_BOOK_NOT_USABLE

	}

	/**
	 * One assignment's share.
	 * @param pay the evaluated share when {@link Outcome#PAYABLE}
	 */
	record Share(UUID assignmentId, UUID providerId, Outcome outcome, @Nullable PayResult pay) {

	}

	/** The end reasons of an assignment released because its occurrence ended or moved. */
	private static final Set<AssignmentEndReason> ENDED_WITH_OCCURRENCE = EnumSet
		.of(AssignmentEndReason.OCCURRENCE_ENDED, AssignmentEndReason.OCCURRENCE_RETIMED);

	private final StaffingService staffing;

	private final AssignmentService assignments;

	private final ProviderDirectory providers;

	private final CatalogueService catalogue;

	private final PayRuleService payRules;

	private final TransactionTemplate outside;

	LateCancellationPay(StaffingService staffing, AssignmentService assignments, ProviderDirectory providers,
			CatalogueService catalogue, PayRuleService payRules, PlatformTransactionManager transactionManager) {
		this.staffing = staffing;
		this.assignments = assignments;
		this.providers = providers;
		this.catalogue = catalogue;
		this.payRules = payRules;
		this.outside = new TransactionTemplate(transactionManager);
		this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
	}

	/**
	 * The share of every assignment owed one, the lead first: ACCEPTED on the occurrence, or released
	 * because the occurrence ended or was retimed at or after {@code decidedAt}, when the change was
	 * decided (that release is the change itself; one before it belongs to an earlier change). A
	 * provider released or replaced for any other reason is owed nothing.
	 */
	List<Share> shares(UUID occurrenceId, Instant decidedAt) {
		return pays(occurrenceId, decidedAt, PayOutcome.LATE_CANCELLED);
	}

	/**
	 * As {@link #shares}, for any pay outcome: the pay of every assignment owed it at {@code at}, the
	 * lead first. {@link VisitEarnings} asks for {@link PayOutcome#COMPLETED} at the visit's completion.
	 */
	List<Share> pays(UUID occurrenceId, Instant at, PayOutcome outcome) {
		return Objects.requireNonNull(this.outside.execute(status -> sharesOutside(occurrenceId, at, outcome)));
	}

	private List<Share> sharesOutside(UUID occurrenceId, Instant decidedAt, PayOutcome outcome) {
		StaffingView view;
		try {
			view = this.staffing.get(occurrenceId);
		}
		catch (OccurrenceNotFoundException | StaffingNotFoundException ex) {
			// Never staffed: no provider is owed anything.
			return List.of();
		}
		Map<UUID, Share> shares = new LinkedHashMap<>();
		List<StaffingView.Slot> slots = new ArrayList<>(view.slots());
		slots.sort((a, b) -> Boolean.compare(a.role() != com.homeservice.api.assignment.AssignmentRole.LEAD,
				b.role() != com.homeservice.api.assignment.AssignmentRole.LEAD));
		for (StaffingView.Slot slot : slots) {
			List<StaffingView.Summary> candidates = new ArrayList<>();
			if (slot.current() != null) {
				candidates.add(slot.current());
			}
			candidates.addAll(slot.past());
			for (StaffingView.Summary summary : candidates) {
				if (owed(summary, decidedAt) && !shares.containsKey(summary.assignmentId())) {
					shares.put(summary.assignmentId(), share(view, slot, summary, outcome));
				}
			}
		}
		return List.copyOf(shares.values());
	}

	private static boolean owed(StaffingView.Summary summary, Instant decidedAt) {
		if (summary.status() == AssignmentStatus.ACCEPTED) {
			return true;
		}
		Instant endedAt = summary.endedAt();
		return summary.status() == AssignmentStatus.RELEASED && summary.endReason() != null
				&& ENDED_WITH_OCCURRENCE.contains(summary.endReason()) && endedAt != null
				&& !endedAt.isBefore(decidedAt);
	}

	private Share share(StaffingView view, StaffingView.Slot slot, StaffingView.Summary summary,
			PayOutcome outcome) {
		UUID assignmentId = summary.assignmentId();
		UUID providerId = summary.providerId();
		AssignmentView assignment;
		PayBookVersion payBook;
		try {
			assignment = this.assignments.get(assignmentId);
			payBook = new PayBookVersion(ref(assignment.pay().payBookRef()), assignment.pay().payBookHash());
		}
		catch (AssignmentNotFoundException | IllegalArgumentException ex) {
			return new Share(assignmentId, providerId, Outcome.PAY_BOOK_NOT_USABLE, null);
		}
		Optional<Skill> skill = skill(view, slot, providerId);
		if (skill.isEmpty()) {
			return new Share(assignmentId, providerId, Outcome.PAY_FACTS_UNKNOWN, null);
		}
		PayResult result;
		try {
			result = this.payRules.evaluate(payBook,
					PayFacts.of(assignmentId, view.occurrenceId(), view.serviceCode() + "." + view.variantCode(),
							skill.get().code(), skill.get().level(), view.startsAt(), view.endsAt(), view.timeZone(),
							outcome));
		}
		catch (NoApplicablePayRuleException ex) {
			return new Share(assignmentId, providerId, Outcome.NO_SHARE_RULE, null);
		}
		catch (InvalidPayBookException | PayBookVersionNotUsableException | ConfigVersionNotFoundException ex) {
			return new Share(assignmentId, providerId, Outcome.PAY_BOOK_NOT_USABLE, null);
		}
		catch (IllegalArgumentException ex) {
			// A commission pay book (no commissionable amount is given for a cancelled visit, open
			// question 2 of #28) or a period longer than the pay rules allow.
			return new Share(assignmentId, providerId, Outcome.PAY_FACTS_UNKNOWN, null);
		}
		if (!result.total().isPositive()) {
			return new Share(assignmentId, providerId, Outcome.ZERO_SHARE, null);
		}
		return new Share(assignmentId, providerId, Outcome.PAYABLE, result);
	}

	private record Skill(String code, @Nullable String level) {

	}

	/** The slot's skill, or the provider's only skill of the service's category, with its level. */
	private Optional<Skill> skill(StaffingView view, StaffingView.Slot slot, UUID providerId) {
		Optional<ProviderCandidateView> provider = this.providers.find(providerId);
		if (provider.isEmpty()) {
			return Optional.empty();
		}
		List<ProviderCandidateView.Skill> held = provider.get().skills();
		String code = slot.skillCode();
		if (code == null) {
			String category;
			try {
				category = this.catalogue.getActiveService(view.serviceCode()).categoryCode();
			}
			catch (ServiceNotFoundException ex) {
				return Optional.empty();
			}
			List<ProviderCandidateView.Skill> ofCategory = held.stream()
				.filter(skill -> skill.categoryCode().equals(category))
				.toList();
			if (ofCategory.size() != 1) {
				return Optional.empty();
			}
			return Optional.of(new Skill(ofCategory.getFirst().skillCode(), ofCategory.getFirst().certificationLevel()));
		}
		String level = held.stream()
			.filter(skill -> skill.skillCode().equals(code))
			.findFirst()
			.map(ProviderCandidateView.Skill::certificationLevel)
			.orElse(null);
		return Optional.of(new Skill(code, level));
	}

	/** A stored pay-book version reference, {@code <type>/<key>/<number>}. */
	static ConfigVersionRef ref(String stored) {
		int last = stored.lastIndexOf('/');
		int first = stored.indexOf('/');
		if (first <= 0 || last == first || last == stored.length() - 1) {
			throw new IllegalArgumentException("Not a config version reference: " + stored);
		}
		return new ConfigVersionRef(stored.substring(0, first), stored.substring(first + 1, last),
				Integer.parseInt(stored.substring(last + 1)));
	}

}
