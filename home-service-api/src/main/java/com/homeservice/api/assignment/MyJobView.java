package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * An ACCEPTED job of the signed-in provider (contract schema {@code MyJob}; P1.K1 upcoming jobs and
 * offline job details). {@code details} are present exactly while {@code detailsStatus} is RELEASED
 * ({@link JobDetailsRelease}).
 */
public record MyJobView(UUID assignmentId, UUID occurrenceId, AssignmentRole role, OccurrenceStatus occurrenceStatus,
		String serviceCode, String variantCode, Instant startsAt, Instant endsAt, ZoneId timeZone,
		CoverageZoneView area, AssignmentView.Pay pay, MyJobDetailsStatus detailsStatus, Instant detailsAvailableFrom,
		Instant offlineRetainUntil, @Nullable Details details, Set<MyJobAction> allowedActions) {

	public MyJobView {
		Objects.requireNonNull(assignmentId, "assignmentId");
		if ((details != null) != (detailsStatus == MyJobDetailsStatus.RELEASED)) {
			throw new IllegalArgumentException("Details are present exactly while they are RELEASED");
		}
		allowedActions = Set.copyOf(allowedActions);
	}

	/** The actions in the contract's order. */
	public List<MyJobAction> orderedActions() {
		return Arrays.stream(MyJobAction.values()).filter(this.allowedActions::contains).toList();
	}

	/**
	 * What the provider needs to get to and do the job (contract schema {@code MyJobDetails}).
	 * <b>Personal data</b> of the customer and of the other team members: never log it or put it in an
	 * event. {@link #toString} leaves it out.
	 *
	 * @param address one value per address-field key of the market's address schema, in display order
	 * @param zoneId the coverage zone of the address
	 * @param location the map pin
	 * @param customerFirstName the first name of the person at home, or null if booking recorded none
	 * @param customerNotes the customer's notes, with anything that looks like a phone number masked,
	 * or null for none
	 * @param team the other providers ACCEPTED on the occurrence
	 */
	public record Details(Map<String, String> address, UUID zoneId, GeoPoint location,
			@Nullable String customerFirstName, @Nullable String customerNotes, List<TeamMember> team) {

		public Details {
			address = Collections.unmodifiableMap(new LinkedHashMap<>(address));
			team = List.copyOf(team);
		}

		/** Leaves out the address, the pin, the name and the notes, which are personal data. */
		@Override
		public String toString() {
			return "Details[fields=" + this.address.keySet() + ", zoneId=" + this.zoneId + ", team=" + this.team.size()
					+ "]";
		}

	}

	/** Another provider ACCEPTED on the same occurrence: first name and role only. */
	public record TeamMember(UUID assignmentId, AssignmentRole role, String firstName) {

		/** Leaves out the first name. */
		@Override
		public String toString() {
			return "TeamMember[assignmentId=" + this.assignmentId + ", role=" + this.role + "]";
		}

	}

}
