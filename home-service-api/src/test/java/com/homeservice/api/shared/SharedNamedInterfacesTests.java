package com.homeservice.api.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.NamedInterface;

import com.homeservice.api.HomeServiceApiApplication;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.inbox.WebhookInbox;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.shared.work.DurableWorkQueue;

/**
 * The outbox, timer and inbox APIs are published to other modules as named interfaces of the
 * shared module, and their implementation (the durable work queue) is not.
 */
class SharedNamedInterfacesTests {

	static final ApplicationModule shared = ApplicationModules.of(HomeServiceApiApplication.class)
		.getModuleByName("shared")
		.orElseThrow();

	@Test
	void eventsTimersAndInboxArePublished() {
		assertThat(shared.getNamedInterfaces().stream().map(NamedInterface::getName))
			.contains("events", "timers", "inbox");
		assertThat(shared.getNamedInterfaces().getByName("events").orElseThrow().contains(ProcessedEvents.class))
			.isTrue();
		assertThat(shared.getNamedInterfaces().getByName("timers").orElseThrow().contains(Timers.class)).isTrue();
		assertThat(shared.getNamedInterfaces().getByName("inbox").orElseThrow().contains(WebhookInbox.class))
			.isTrue();
	}

	@Test
	void theWorkQueueIsInternal() {
		assertThat(shared.getNamedInterfaces().stream().map(NamedInterface::getName)).doesNotContain("work");
		assertThat(shared.getNamedInterfaces()
			.containsInExplicitInterface(new ClassFileImporter().importClass(DurableWorkQueue.class))).isFalse();
	}

}
