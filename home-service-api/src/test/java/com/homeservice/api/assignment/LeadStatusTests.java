package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.homeservice.api.scheduling.agreement.LeadEvent;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/** Which lead row an occurrence takes, from its status and whether a LEAD is ACCEPTED (STATUS DOMAINS). */
class LeadStatusTests {

	@Test
	void aLeadConfirmsAScheduledOccurrenceAndReplacesAConfirmedOne() {
		assertThat(LeadStatus.event(OccurrenceStatus.SCHEDULED, true)).isEqualTo(LeadEvent.CONFIRM_PROVIDER);
		assertThat(LeadStatus.event(OccurrenceStatus.PROVIDER_CONFIRMED, true)).isEqualTo(LeadEvent.REPLACE_LEAD);
		assertThat(LeadStatus.event(OccurrenceStatus.EN_ROUTE, true)).isEqualTo(LeadEvent.REPLACE_LEAD);
	}

	@Test
	void noLeadReleasesAConfirmedOccurrenceAndLeavesAScheduledOne() {
		assertThat(LeadStatus.event(OccurrenceStatus.PROVIDER_CONFIRMED, false)).isEqualTo(LeadEvent.RELEASE_LEAD);
		assertThat(LeadStatus.event(OccurrenceStatus.EN_ROUTE, false)).isEqualTo(LeadEvent.RELEASE_LEAD);
		assertThat(LeadStatus.event(OccurrenceStatus.SCHEDULED, false)).isNull();
	}

	@Test
	void anOccurrenceThatHasBegunOrEndedTakesNoLeadRow() {
		for (OccurrenceStatus status : OccurrenceStatus.values()) {
			if (status == OccurrenceStatus.SCHEDULED || status == OccurrenceStatus.PROVIDER_CONFIRMED
					|| status == OccurrenceStatus.EN_ROUTE) {
				continue;
			}
			assertThat(LeadStatus.event(status, true)).as(status.name()).isNull();
			assertThat(LeadStatus.event(status, false)).as(status.name()).isNull();
		}
	}

}
