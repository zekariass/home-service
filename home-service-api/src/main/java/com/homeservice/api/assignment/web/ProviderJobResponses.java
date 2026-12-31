package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentView;
import com.homeservice.api.assignment.MyJobAction;
import com.homeservice.api.assignment.MyJobDetailsStatus;
import com.homeservice.api.assignment.MyJobOfferStatus;
import com.homeservice.api.assignment.MyJobOfferView;
import com.homeservice.api.assignment.MyJobView;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The response bodies of the provider app's job offers and jobs (assignment.yaml MyJobOffer,
 * MyJobOfferList, MyJob, MyJobList, JobPay). The pay is the provider's own, without the pay-book
 * version staff see; the details carry personal data and are never logged.
 */
final class ProviderJobResponses {

	private ProviderJobResponses() {
	}

	private static MoneyAmount amount(Money money, CurrencyDefinitions currencies) {
		return MoneyAmount.of(money, currencies.require(money.currency()));
	}

	/** Contract schema {@code JobPay}. */
	record JobPayResponse(MoneyAmount total, List<AssignmentResponses.PayLineResponse> lines,
			AssignmentResponses.PayBasis basis, boolean publicHoliday) {

		static JobPayResponse from(AssignmentView.Pay pay, CurrencyDefinitions currencies) {
			return new JobPayResponse(amount(pay.total(), currencies),
					pay.lines()
						.stream()
						.map(line -> new AssignmentResponses.PayLineResponse(
								AssignmentResponses.PayLineType.valueOf(line.type()), amount(line.amount(), currencies),
								line.paidMinutes()))
						.toList(),
					AssignmentResponses.PayBasis.SCHEDULED_TIME, pay.publicHoliday());
		}

	}

	/** Contract schema {@code LocalizedName} (markets.yaml). */
	record LocalizedNameResponse(String language, String text) {

		static List<LocalizedNameResponse> from(List<LocalizedName> names) {
			return names.stream().map(name -> new LocalizedNameResponse(name.languageCode(), name.name())).toList();
		}

	}

	/** Contract schema {@code CoverageZone} (markets.yaml): the approximate area. */
	record AreaResponse(UUID id, UUID cityId, String name, boolean illustrative, List<LocalizedNameResponse> names) {

		static AreaResponse from(CoverageZoneView zone) {
			return new AreaResponse(zone.id(), zone.cityId(), zone.name(), zone.illustrative(),
					LocalizedNameResponse.from(zone.names()));
		}

	}

	/** Contract schema {@code MyJobOffer}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyJobOfferResponse(UUID assignmentId, MyJobOfferStatus status, AssignmentRole role, int teamSize,
			String serviceCode, String variantCode, Instant startsAt, Instant endsAt, String timeZone,
			AreaResponse area, @Nullable Integer approximateDistanceKm, JobPayResponse pay, @Nullable Instant offeredAt,
			@Nullable Instant responseWindowOpensAt, @Nullable Instant respondBy, @Nullable Instant decidedAt,
			List<MyJobAction> allowedActions) {

		static MyJobOfferResponse from(MyJobOfferView offer, CurrencyDefinitions currencies) {
			return new MyJobOfferResponse(offer.assignmentId(), offer.status(), offer.role(), offer.teamSize(),
					offer.serviceCode(), offer.variantCode(), offer.startsAt(), offer.endsAt(), offer.timeZone().getId(),
					AreaResponse.from(offer.area()), offer.approximateDistanceKm(),
					JobPayResponse.from(offer.pay(), currencies), offer.offeredAt(), offer.responseWindowOpensAt(),
					// Shown while OPEN (assignment.yaml MyJobOffer respondBy).
					(offer.status() == MyJobOfferStatus.OPEN) ? offer.respondBy() : null, offer.decidedAt(),
					offer.orderedActions());
		}

	}

	/** Contract schema {@code MyJobOfferList}. */
	record MyJobOfferListResponse(List<MyJobOfferResponse> items) {

	}

	/** Contract schema {@code ServiceAddress} (booking.yaml). */
	record ServiceAddressResponse(Map<String, String> values, @Nullable UUID zoneId) {

		@Override
		public String toString() {
			return "ServiceAddressResponse[fields=" + this.values.keySet() + ", zoneId=" + this.zoneId + "]";
		}

	}

	/** Contract schema {@code MyJobTeamMember}. */
	record TeamMemberResponse(UUID assignmentId, AssignmentRole role, String firstName) {

		@Override
		public String toString() {
			return "TeamMemberResponse[assignmentId=" + this.assignmentId + ", role=" + this.role + "]";
		}

	}

	/** Contract schema {@code MyJobDetails}: personal data, never logged. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record DetailsResponse(ServiceAddressResponse serviceAddress, AssignmentResponses.PinResponse location,
			@Nullable String customerFirstName, @Nullable String customerNotes, List<TeamMemberResponse> team) {

		static DetailsResponse from(MyJobView.Details details) {
			return new DetailsResponse(new ServiceAddressResponse(details.address(), details.zoneId()),
					new AssignmentResponses.PinResponse(details.location().latitude(), details.location().longitude()),
					details.customerFirstName(), details.customerNotes(),
					details.team()
						.stream()
						.map(member -> new TeamMemberResponse(member.assignmentId(), member.role(), member.firstName()))
						.toList());
		}

		@Override
		public String toString() {
			return "DetailsResponse[team=" + this.team.size() + "]";
		}

	}

	/** Contract schema {@code MyJob}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyJobResponse(UUID assignmentId, UUID occurrenceId, AssignmentRole role, OccurrenceStatus occurrenceStatus,
			String serviceCode, String variantCode, Instant startsAt, Instant endsAt, String timeZone,
			AreaResponse area, JobPayResponse pay, MyJobDetailsStatus detailsStatus, Instant detailsAvailableFrom,
			Instant offlineRetainUntil, @Nullable DetailsResponse details, List<MyJobAction> allowedActions) {

		static MyJobResponse from(MyJobView job, CurrencyDefinitions currencies) {
			MyJobView.Details details = job.details();
			return new MyJobResponse(job.assignmentId(), job.occurrenceId(), job.role(), job.occurrenceStatus(),
					job.serviceCode(), job.variantCode(), job.startsAt(), job.endsAt(), job.timeZone().getId(),
					AreaResponse.from(job.area()), JobPayResponse.from(job.pay(), currencies), job.detailsStatus(),
					job.detailsAvailableFrom(), job.offlineRetainUntil(),
					(details != null) ? DetailsResponse.from(details) : null, job.orderedActions());
		}

		@Override
		public String toString() {
			return "MyJobResponse[assignmentId=" + this.assignmentId + ", detailsStatus=" + this.detailsStatus + "]";
		}

	}

	/** Contract schema {@code MyJobList}. */
	record MyJobListResponse(List<MyJobResponse> items) {

	}

}
