package com.homeservice.api.support;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.assignment.SafeguardingClearanceSource.Verdict;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.RecordedCheckView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.support.SafeguardingRequirementsView.Item;
import com.homeservice.api.support.SafeguardingRequirementsView.RequirementSet;
import com.homeservice.api.support.persistence.MeetAndGreetEntity;
import com.homeservice.api.support.persistence.MeetAndGreetRepository;
import com.homeservice.api.training.TrainingCompletionView;
import com.homeservice.api.training.TrainingCompletions;

/**
 * Safeguarding clearances (support.yaml CLEARANCE; Plan P1.S1): whether a provider meets a service's
 * safeguarding requirements now, computed from stored data on every call, never from a cached copy.
 * <ul>
 * <li>PROVIDER_CHECK: the provider module's check is satisfied (its latest outcome PASSED, not
 * expired, its document not revoked) and, with {@code reverifyAfterMonths}, recorded within that many
 * months (Q3, REVERIFICATION_DUE).</li>
 * <li>TRAINING_MODULE: a COMPLETED completion of the module (the safeguarding module,
 * {@code safeguarding-basics}, Q4), within {@code reverifyAfterMonths} when set.</li>
 * <li>MEET_AND_GREET: an APPROVED meet-and-greet of the provider with the household (the recipient
 * customer, Q5) in the service's category, within {@code reverifyAfterMonths} of its approval when
 * set.</li>
 * </ul>
 * A lapse is seen at once by every caller, since nothing is cached (Q9). A re-verification interval
 * is counted in whole months from the local date it rests on, in the market's time zone: it holds
 * up to the day before that date plus the interval. FAIL CLOSED: a market without configuration,
 * and a service whose tier has no set and no override, clear nobody. Works in the caller's market
 * scope.
 */
@Service
public class SafeguardingClearances {

	/** The statuses of a meet-and-greet that count for the MEET_AND_GREET requirement. */
	private static final Set<String> APPROVED = Set.of(MeetAndGreetStatus.APPROVED.name());

	private final SafeguardingRequirements requirements;

	private final CatalogueService catalogue;

	private final ProviderDirectory providers;

	private final ProviderEligibilityService eligibility;

	private final TrainingCompletions training;

	private final MeetAndGreetRepository meetAndGreets;

	private final MarketService markets;

	private final Clock clock;

	SafeguardingClearances(SafeguardingRequirements requirements, CatalogueService catalogue,
			ProviderDirectory providers, ProviderEligibilityService eligibility, TrainingCompletions training,
			MeetAndGreetRepository meetAndGreets, MarketService markets, Clock clock) {
		this.requirements = requirements;
		this.catalogue = catalogue;
		this.providers = providers;
		this.eligibility = eligibility;
		this.training = training;
		this.meetAndGreets = meetAndGreets;
		this.markets = markets;
		this.clock = clock;
	}

	/**
	 * The provider's clearance for the service, and for the household when given
	 * ({@code getAdminProviderSafeguardingClearance}). Without a household, MEET_AND_GREET items are
	 * NOT_EVALUATED and the clearance is not met.
	 * @throws SafeguardingNotFoundException for a provider the market does not have
	 * @throws InvalidSafeguardingInputException {@code service_unknown} for a service not active in
	 * the market
	 */
	@Transactional(readOnly = true)
	public SafeguardingClearanceView check(UUID providerId, String serviceCode, @Nullable UUID customerId) {
		MarketScope.require();
		if (this.providers.find(providerId).isEmpty()) {
			throw new SafeguardingNotFoundException();
		}
		ServiceView service = activeService(serviceCode, "/serviceCode");
		Optional<SafeguardingRequirementsView> config = this.requirements.current();
		Optional<RequirementSet> set = config.flatMap(found -> found.forService(service.code(), service.riskTier().code()));
		Instant now = this.clock.instant();
		if (set.isEmpty()) {
			return new SafeguardingClearanceView(providerId, service.code(), service.riskTier().code(), customerId,
					config.map(SafeguardingRequirementsView::version).orElse(0), false, false, List.of(), now);
		}
		List<SafeguardingClearanceView.Item> items = new ArrayList<>(
				providerItems(providerId, set.get(), today()));
		for (Item item : set.get().ofKind(SafeguardingRequirementKind.MEET_AND_GREET)) {
			items.add(meetAndGreetItem(item, providerId, customerId, service.categoryCode()));
		}
		boolean met = items.stream().allMatch(SafeguardingClearanceView.Item::isMet);
		return new SafeguardingClearanceView(providerId, service.code(), service.riskTier().code(), customerId,
				config.get().version(), true, met, items, now);
	}

	/**
	 * Whether the provider meets every requirement of the service but the meet-and-greet: the
	 * provider record's eligibility for the service, and every PROVIDER_CHECK and TRAINING_MODULE
	 * item (Q6(b): an unvetted or untrained provider never meets the household). False when the
	 * requirements are not configured.
	 */
	@Transactional(readOnly = true)
	public boolean clearedBeforeMeetAndGreet(UUID providerId, ServiceView service) {
		MarketScope.require();
		Optional<RequirementSet> set = setFor(service);
		if (set.isEmpty() || !this.eligibility.isEligible(providerId, service.code())) {
			return false;
		}
		return providerItems(providerId, set.get(), today()).stream().allMatch(SafeguardingClearanceView.Item::isMet);
	}

	/**
	 * The verdict of each provider for assignment (support.yaml, MODULE DEPENDENCIES): the
	 * meet-and-greet is checked first, for all of them in one read, and the other items only for those
	 * who have one, so a candidate search asks the provider and training modules only about the few
	 * providers who met the household. When the tier recorded with the request or agreement differs
	 * from the service's current one, both sets apply (the stricter wins), as assignment's own check
	 * of the tiers does. FAIL CLOSED: a tier with no set, or a service not active in the market,
	 * clears nobody.
	 * <p>
	 * It joins the caller's transaction (an assignment step's). It looks the service up without a
	 * lookup that throws, so an unknown or inactive service answers "not cleared" and the caller's
	 * transaction commits; a failure it cannot answer (a failed statement) spoils that transaction,
	 * and the caller fails with an error ({@code SafeguardingGate}).
	 */
	@Transactional(readOnly = true)
	public Map<UUID, Verdict> verdicts(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			boolean forPlacement, Collection<UUID> providerIds) {
		MarketScope.require();
		Map<UUID, Verdict> verdicts = new HashMap<>();
		Optional<ServiceSummaryView> active = this.catalogue.findActiveServices(null, null)
			.stream()
			.filter(found -> found.code().equals(serviceCode))
			.findFirst();
		if (active.isEmpty()) {
			providerIds.forEach(id -> verdicts.put(id, Verdict.REQUIREMENT_NOT_MET));
			return verdicts;
		}
		ServiceSummaryView service = active.get();
		Optional<SafeguardingRequirementsView> config = this.requirements.current();
		List<Optional<RequirementSet>> sets = new ArrayList<>();
		sets.add(config.flatMap(found -> found.forService(service.code(), service.riskTierCode())));
		if (!recordedRiskTierCode.equals(service.riskTierCode())) {
			sets.add(config.flatMap(found -> found.forService(service.code(), recordedRiskTierCode)));
		}
		providerIds.forEach(id -> verdicts.put(id, Verdict.CLEARED));
		boolean inPersonOnly = inPersonOnly(forPlacement, service.categoryCode(), config);
		for (Optional<RequirementSet> set : sets) {
			Map<UUID, Verdict> forSet = verdicts(service.categoryCode(), set, customerId, inPersonOnly, providerIds);
			forSet.forEach((id, verdict) -> verdicts.merge(id, verdict, SafeguardingClearances::stricter));
		}
		return verdicts;
	}

	/** The stricter verdict; a missing meet-and-greet is named before another requirement. */
	static Verdict stricter(Verdict first, Verdict second) {
		return (rank(first) >= rank(second)) ? first : second;
	}

	private static int rank(Verdict verdict) {
		return switch (verdict) {
			case CLEARED -> 0;
			case REQUIREMENT_NOT_MET -> 1;
			case MEET_AND_GREET_NOT_RECORDED -> 2;
		};
	}

	/**
	 * Whether only an IN_PERSON approval clears: for a placement in a category the market lists
	 * ({@code inPersonFirstPlacementCategoryCodes}; every category when the list cannot be read, fail
	 * closed). Owner decision 2027-01-01 (support.yaml Q6): a childcare placement needs an approved
	 * in-person meet-and-greet with the household in the category; an earlier in-person one counts,
	 * even one held for a one-time visit, and a video approval never clears a placement.
	 */
	static boolean inPersonOnly(boolean forPlacement, String categoryCode,
			Optional<SafeguardingRequirementsView> config) {
		return forPlacement && config.map(SafeguardingRequirementsView::inPersonFirstPlacementCategoryCodes)
			.map(listed -> listed.contains(categoryCode))
			.orElse(true);
	}

	private Map<UUID, Verdict> verdicts(String categoryCode, Optional<RequirementSet> set, @Nullable UUID customerId,
			boolean inPersonOnly, Collection<UUID> providerIds) {
		Map<UUID, Verdict> verdicts = new HashMap<>();
		if (set.isEmpty()) {
			providerIds.forEach(id -> verdicts.put(id, Verdict.REQUIREMENT_NOT_MET));
			return verdicts;
		}
		LocalDate today = today();
		List<UUID> remaining = new ArrayList<>(providerIds);
		List<Item> meetAndGreet = set.get().ofKind(SafeguardingRequirementKind.MEET_AND_GREET);
		if (!meetAndGreet.isEmpty()) {
			Set<UUID> met = (customerId == null) ? Set.of()
					: approvedWith(customerId, categoryCode, providerIds, meetAndGreet, today, inPersonOnly).keySet();
			remaining.removeIf(id -> {
				if (met.contains(id)) {
					return false;
				}
				verdicts.put(id, Verdict.MEET_AND_GREET_NOT_RECORDED);
				return true;
			});
		}
		for (UUID id : remaining) {
			boolean cleared = providerItems(id, set.get(), today).stream()
				.allMatch(SafeguardingClearanceView.Item::isMet);
			verdicts.put(id, cleared ? Verdict.CLEARED : Verdict.REQUIREMENT_NOT_MET);
		}
		return verdicts;
	}

	/** The set that applies to the service, if the market has one. */
	Optional<RequirementSet> setFor(ServiceView service) {
		return this.requirements.current().flatMap(found -> found.forService(service.code(), service.riskTier().code()));
	}

	/** The active service, or 422 {@code service_unknown} at the pointer. */
	ServiceView activeService(String serviceCode, String pointer) {
		try {
			return this.catalogue.getActiveService(serviceCode);
		}
		catch (ServiceNotFoundException ex) {
			throw new InvalidSafeguardingInputException("The service is not active in the market.", pointer,
					"service_unknown");
		}
	}

	private List<SafeguardingClearanceView.Item> providerItems(UUID providerId, RequirementSet set, LocalDate today) {
		List<SafeguardingClearanceView.Item> items = new ArrayList<>();
		List<Item> checks = set.ofKind(SafeguardingRequirementKind.PROVIDER_CHECK);
		if (!checks.isEmpty()) {
			EnumSet<PipelineStage> stages = EnumSet.noneOf(PipelineStage.class);
			checks.forEach(item -> stages.add(java.util.Objects.requireNonNull(item.providerStage())));
			Map<PipelineStage, RecordedCheckView> recorded = this.eligibility.recordedChecks(providerId, stages);
			for (Item item : checks) {
				RecordedCheckView check = recorded.get(item.providerStage());
				if (check == null || !check.satisfied() || check.recordedAt() == null) {
					items.add(SafeguardingClearanceView.Item.notMet(item, SafeguardingClearanceReason.CHECK_NOT_SATISFIED));
					continue;
				}
				LocalDate until = earliest(check.validUntil(), lastDay(check.recordedAt(), item.reverifyAfterMonths()));
				items.add((until != null && until.isBefore(today))
						? SafeguardingClearanceView.Item.notMet(item, SafeguardingClearanceReason.REVERIFICATION_DUE)
						: SafeguardingClearanceView.Item.met(item, until, null));
			}
		}
		for (Item item : set.ofKind(SafeguardingRequirementKind.TRAINING_MODULE)) {
			Optional<TrainingCompletionView> completion = this.training.findCompleted(providerId,
					java.util.Objects.requireNonNull(item.trainingModuleCode()));
			if (completion.isEmpty()) {
				items.add(SafeguardingClearanceView.Item.notMet(item, SafeguardingClearanceReason.TRAINING_NOT_COMPLETED));
				continue;
			}
			LocalDate until = lastDay(completion.get().completedAt(), item.reverifyAfterMonths());
			items.add((until != null && until.isBefore(today))
					? SafeguardingClearanceView.Item.notMet(item, SafeguardingClearanceReason.REVERIFICATION_DUE)
					: SafeguardingClearanceView.Item.met(item, until, null));
		}
		return items;
	}

	private SafeguardingClearanceView.Item meetAndGreetItem(Item item, UUID providerId, @Nullable UUID customerId,
			String categoryCode) {
		if (customerId == null) {
			return new SafeguardingClearanceView.Item(item.code(), item.kind(), SafeguardingItemStatus.NOT_EVALUATED,
					SafeguardingClearanceReason.HOUSEHOLD_NOT_GIVEN, null, null);
		}
		// The staff view answers for a visit: any approved mode counts (a placement's in-person rule
		// applies in assignment's verdicts, which know the work).
		Map<UUID, MeetAndGreetEntity> approved = approvedWith(customerId, categoryCode, List.of(providerId), List.of(item),
				today(), false);
		MeetAndGreetEntity found = approved.get(providerId);
		if (found == null) {
			return SafeguardingClearanceView.Item.notMet(item, SafeguardingClearanceReason.MEET_AND_GREET_NOT_APPROVED);
		}
		return SafeguardingClearanceView.Item.met(item,
				lastDay(java.util.Objects.requireNonNull(found.getDecidedAt()), item.reverifyAfterMonths()), found.id());
	}

	/**
	 * The providers' APPROVED meet-and-greets with the household in the category, still in date;
	 * held IN_PERSON only when {@code inPersonOnly}.
	 */
	private Map<UUID, MeetAndGreetEntity> approvedWith(UUID customerId, String categoryCode,
			Collection<UUID> providerIds, List<Item> items, LocalDate today, boolean inPersonOnly) {
		Map<UUID, MeetAndGreetEntity> approved = new HashMap<>();
		if (providerIds.isEmpty()) {
			return approved;
		}
		for (MeetAndGreetEntity found : this.meetAndGreets.findForHousehold(customerId, categoryCode, providerIds,
				APPROVED)) {
			boolean inDate = items.stream().allMatch(item -> {
				LocalDate until = lastDay(java.util.Objects.requireNonNull(found.getDecidedAt()), item.reverifyAfterMonths());
				return until == null || !until.isBefore(today);
			});
			boolean modeCounts = !inPersonOnly || MeetAndGreetMode.IN_PERSON.name().equals(found.getMode());
			if (inDate && modeCounts) {
				approved.put(found.getProviderId(), found);
			}
		}
		return approved;
	}

	/** The last day a thing recorded at {@code at} holds under the interval, or null without one. */
	private @Nullable LocalDate lastDay(Instant at, @Nullable Integer months) {
		if (months == null) {
			return null;
		}
		return at.atZone(zone()).toLocalDate().plusMonths(months).minusDays(1);
	}

	private static @Nullable LocalDate earliest(@Nullable LocalDate first, @Nullable LocalDate second) {
		if (first == null) {
			return second;
		}
		return (second == null || first.isBefore(second)) ? first : second;
	}

	private ZoneId zone() {
		return this.markets.currentMarket().timeZone();
	}

	private LocalDate today() {
		return this.clock.instant().atZone(zone()).toLocalDate();
	}

}
