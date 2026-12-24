package com.homeservice.api.shared.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

import com.homeservice.api.IntegrationTest;

/**
 * The {@code test} profile runs neither Spring Modulith's staleness monitor nor the scheduled
 * housekeeping. Both measure time with the application {@code Clock}, which tests move on by hours
 * or days: the monitor would mark a listener that is still running {@code FAILED}, and the
 * clean-up of the billing fixtures would delete rows under it.
 */
@IntegrationTest
class TestProfileEventsIntegrationTest {

	@Autowired
	List<ScheduledTaskHolder> taskHolders;

	@Autowired
	EventsProperties properties;

	@Test
	void theStalenessMonitorIsNotScheduled() {
		List<String> tasks = this.taskHolders.stream()
			.flatMap(holder -> holder.getScheduledTasks().stream())
			.map(ScheduledTask::getTask)
			.map(task -> task.getRunnable().getClass().getName() + " " + task)
			.toList();

		assertThat(tasks).as("the housekeeping methods are scheduled, so the holders are the right ones")
			.anyMatch(task -> task.contains("EventPublicationHousekeeping"));
		assertThat(tasks).noneMatch(task -> task.contains("StalenessMonitor"));
	}

	@Test
	void housekeepingIsOff() {
		assertThat(this.properties.isHousekeepingEnabled()).isFalse();
	}

}
