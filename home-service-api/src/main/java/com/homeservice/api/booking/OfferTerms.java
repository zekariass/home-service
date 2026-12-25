package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ScopeItemKind;
import com.homeservice.api.catalogue.ScopeItemView;
import com.homeservice.api.catalogue.ServiceFormNotFoundException;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.catalogue.forms.AnswerError;
import com.homeservice.api.catalogue.forms.InvalidFormAnswersException;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.pricing.InvalidPriceInputException;
import com.homeservice.api.pricing.PriceBookFormMismatchException;
import com.homeservice.api.pricing.PriceBookNotFoundException;
import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.pricing.PriceRequest;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.pricing.PricingService;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyService;

import tools.jackson.databind.node.ObjectNode;

/**
 * The offer builder (Design §6.1, §8.3): checks the operator's choices for a version and works out
 * the rest of its terms. The price is a new snapshot from the price book in effect now (Design
 * §5.6), the scope is the catalogue's, the policies are those in force for the variant's policy
 * key, and the time zone is the city's of the request's address, checked again now.
 */
@Component
class OfferTerms {

	private final CatalogueService catalogue;

	private final ServiceForms forms;

	private final PricingService pricing;

	private final PayRuleService payRules;

	private final PolicyService policies;

	private final ServiceLocationCheck locations;

	private final BusinessCalendarService calendar;

	private final RequestService requests;

	private final BookingProperties properties;

	private final Clock clock;

	OfferTerms(CatalogueService catalogue, ServiceForms forms, PricingService pricing, PayRuleService payRules,
			PolicyService policies, ServiceLocationCheck locations, BusinessCalendarService calendar,
			RequestService requests, BookingProperties properties, Clock clock) {
		this.catalogue = catalogue;
		this.forms = forms;
		this.pricing = pricing;
		this.payRules = payRules;
		this.policies = policies;
		this.locations = locations;
		this.calendar = calendar;
		this.requests = requests;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * The terms of a version with these choices.
	 * @param formNumber the form version the answers were given to
	 * @param answers the answers after the operator's corrections
	 * @throws InvalidBookingInputException with every problem
	 */
	OfferVersionEntity.Terms build(RequestEntity request, OfferDraft draft, int formNumber, ObjectNode answers) {
		List<InputError> errors = new ArrayList<>();
		ServiceView service;
		try {
			service = this.catalogue.getActiveService(request.getServiceCode());
		}
		catch (ServiceNotFoundException ex) {
			throw new InvalidBookingInputException("The service is no longer available.",
					new InputError("/variantCode", "not_available"));
		}
		VariantView variant = service.variants().stream().filter(candidate -> candidate.code()
			.equals(draft.variantCode())).findFirst().orElse(null);
		if (variant == null) {
			errors.add(new InputError("/variantCode", "unknown"));
		}
		if (request.getModel() != null && kindOf(request.getModel()) != draft.agreementKind()) {
			// OPEN-QUESTION (P1.A0-C, Q20): an offer for another model is not settled; the kinds correspond.
			errors.add(new InputError("/agreementKind", "does_not_fit_model"));
		}
		if (draft.providerArrangement().kind() == ProviderArrangementKind.PROVISIONALLY_ALLOCATED) {
			// OPEN-QUESTION (P1.A1, Q-A1-4): provisional allocation needs provider eligibility and
			// holds (assignment module, P1.C1), which do not exist yet. Placeholder: refused.
			errors.add(new InputError("/providerArrangement/providerId", "provider_not_eligible"));
		}
		Map<String, String> address = request.getServiceAddress();
		ServiceLocationCheck.Result location = null;
		if (address == null) {
			errors.add(new InputError("/serviceAddress", "required"));
		}
		else {
			location = this.locations.check(address, service.zoneIds(), "/serviceAddress");
			errors.addAll(location.errors());
		}
		if (location != null && location.timeZone() != null) {
			errors.addAll(this.requests.checkSchedule(draft.schedule(), modelOf(draft.agreementKind()),
					location.timeZone(), "/schedule"));
			if (draft.schedule() instanceof ScheduleRule.OneTime oneTime && !oneTime.date()
				.atTime(oneTime.startTime()).atZone(location.timeZone()).toInstant().isAfter(this.clock.instant())
					&& errors.stream().noneMatch(error -> error.pointer().startsWith("/schedule"))) {
				errors.add(new InputError("/schedule/startTime", "in_the_past"));
			}
		}
		AnsweredForm answered = null;
		try {
			answered = this.forms.answer(request.getServiceCode(), formNumber, answers);
		}
		catch (InvalidFormAnswersException ex) {
			for (AnswerError error : ex.errors()) {
				errors.add(new InputError((error.question() == null) ? "/answerChanges"
						: "/answerChanges/set/" + error.question(), error.code().code()));
			}
		}
		catch (ServiceFormNotFoundException ex) {
			errors.add(new InputError("/answerChanges/formVersion", "unknown_version"));
		}
		RequestService.throwIfAny(errors);
		Set<PriceCondition> conditions = EnumSet.noneOf(PriceCondition.class);
		conditions.addAll(draft.conditions());
		if (draft.schedule() instanceof ScheduleRule.OneTime oneTime
				&& this.calendar.calendar().isHoliday(oneTime.date())) {
			conditions.add(PriceCondition.PUBLIC_HOLIDAY);
		}
		PriceSnapshotView snapshot;
		try {
			snapshot = this.pricing.createSnapshot(new PriceRequest(draft.variantCode(), answered, conditions));
		}
		catch (PriceBookNotFoundException | PriceBookFormMismatchException | InvalidPriceInputException ex) {
			throw new InvalidBookingInputException("No price can be calculated for this offer.",
					new InputError("/variantCode", "no_price"));
		}
		Instant now = this.clock.instant();
		OfferVersionEntity.PayBookRef payBook = this.payRules.activeAt(this.properties.payBookKey(), now)
			.map(version -> new OfferVersionEntity.PayBookRef(version.ref().key(), version.ref().number(),
					version.contentHash()))
			.orElse(null);
		List<ScopeItem> inclusions = new ArrayList<>();
		List<ScopeItem> exclusions = new ArrayList<>();
		List<ScopeItemView> scope = new ArrayList<>(service.scope());
		scope.addAll(variant.scope());
		for (ScopeItemView item : scope) {
			(item.kind() == ScopeItemKind.INCLUDED ? inclusions : exclusions)
				.add(new ScopeItem(item.code(), item.names()));
		}
		String policyKey = AgreementCreation.policyKey(request.getServiceCode(), draft.variantCode());
		List<PolicyRef> policyRefs = new ArrayList<>();
		for (PolicyKind kind : PolicyKind.values()) {
			this.policies.activeAt(kind, policyKey, now)
				.ifPresent(version -> policyRefs.add(new PolicyRef(kind, version.ref().key(), version.ref().number(),
						version.contentHash())));
		}
		return new OfferVersionEntity.Terms(draft.agreementKind(), draft.variantCode(), draft.schedule(),
				location.timeZone(), formNumber, answered.formVersionId(), (ObjectNode) answered.answers(),
				conditions, snapshot.id(), payBook, inclusions, exclusions, policyRefs, draft.providerArrangement(),
				draft.messageToCustomer());
	}

	/** The choices of a version, to build a revision from (without the PUBLIC_HOLIDAY the backend set). */
	static OfferDraft choicesOf(OfferVersionEntity version) {
		Set<PriceCondition> asserted = EnumSet.noneOf(PriceCondition.class);
		asserted.addAll(version.getConditions());
		asserted.remove(PriceCondition.PUBLIC_HOLIDAY);
		return new OfferDraft(version.getVariantCode(), version.getAgreementKind(), version.getSchedule(), null,
				asserted, version.getProviderArrangement(), version.getMessageToCustomer());
	}

	static AgreementKind kindOf(ServiceModel model) {
		return switch (model) {
			case ONE_TIME_VISIT -> AgreementKind.ONE_TIME_ORDER;
			case RECURRING_PLAN -> AgreementKind.RECURRING_PLAN;
			case PLACEMENT -> AgreementKind.PLACEMENT;
		};
	}

	private static ServiceModel modelOf(AgreementKind kind) {
		return switch (kind) {
			case ONE_TIME_ORDER -> ServiceModel.ONE_TIME_VISIT;
			case RECURRING_PLAN -> ServiceModel.RECURRING_PLAN;
			case PLACEMENT -> ServiceModel.PLACEMENT;
		};
	}

	/** Whether the version's choices still fit the date: used when it is sent. */
	boolean scheduleStillAhead(OfferVersionEntity version) {
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), version.getTimeZone());
		if (version.getSchedule() instanceof ScheduleRule.OneTime oneTime) {
			return oneTime.date().atTime(oneTime.startTime()).atZone(version.getTimeZone()).toInstant()
				.isAfter(this.clock.instant());
		}
		return !version.getSchedule().startsOn().isBefore(today);
	}

}
