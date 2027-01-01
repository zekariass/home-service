package com.homeservice.api.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/** The lapse reminder (support.yaml IMPLEMENTATION STATUS P1.S1-2). Fake data only. */
class SafeguardingLapsesTests {

	static final Instant NOW = Instant.parse("2033-05-12T06:00:00Z");

	static final LocalDate LAPSE_DAY = LocalDate.of(2033, 6, 11);

	final UUID providerId = UuidV7.next();

	final SafeguardingClearances clearances = mock(SafeguardingClearances.class);

	final NotificationService notifications = mock(NotificationService.class);

	final ProviderDirectory providers = mock(ProviderDirectory.class);

	SafeguardingLapses lapses;

	@BeforeEach
	void setUp() {
		this.lapses = new SafeguardingLapses(this.clearances, mock(SafeguardingRequirements.class), mock(Timers.class),
				mock(ProcessedEvents.class), mock(ApplicationEventPublisher.class), this.notifications, this.providers,
				mock(CatalogueService.class), mock(MarketService.class), mock(TransactionTemplate.class),
				Clock.fixed(NOW, ZoneOffset.UTC));
		when(this.clearances.startOf(LAPSE_DAY)).thenReturn(Instant.parse("2033-06-10T21:00:00Z"));
		when(this.clearances.lapseDays(this.providerId, false)).thenReturn(Set.of(LAPSE_DAY));
	}

	@Test
	void theReminderNamesTheLastDayTheCheckIsValid() {
		provider(ProviderStatus.ACTIVE);

		this.lapses.remind(reminder());

		ArgumentCaptor<NotificationRequest> sent = ArgumentCaptor.forClass(NotificationRequest.class);
		verify(this.notifications).dispatch(sent.capture());
		assertThat(sent.getValue().arguments())
			.containsExactly(Map.entry("validUntil", TemplateArgument.date(LAPSE_DAY.minusDays(1))));
	}

	@Test
	void anOffboardedProviderIsNotReminded() {
		provider(ProviderStatus.OFFBOARDED);

		this.lapses.remind(reminder());

		verify(this.notifications, never()).dispatch(any());
	}

	private void provider(ProviderStatus status) {
		when(this.providers.find(this.providerId)).thenReturn(Optional.of(new ProviderCandidateView(this.providerId,
				"PR-TEST01", status, "Example", List.of(), null, List.of(), List.of(), List.of(), null)));
	}

	private Timer reminder() {
		return new Timer(UuidV7.next(), TimerTarget.of("support.provider-clearance", this.providerId),
				"support.clearance-lapse-reminder", UuidV7.next(), Map.of("lapseDay", LAPSE_DAY.toString()),
				"test-reminder", NOW, TimerStatus.FIRED, 1, NOW, null, NOW, NOW, null);
	}

}
