package com.homeservice.api.administration.versioning;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Records every {@link ConfigVersionPublished} as it is published, synchronously inside the
 * publishing transaction, so tests can check that publication published it. Test-only bean.
 */
@Component
public class ConfigVersionPublishedRecorder {

	private final List<ConfigVersionPublished> events = new CopyOnWriteArrayList<>();

	@EventListener
	void on(ConfigVersionPublished event) {
		this.events.add(event);
	}

	/** The events published for one version. */
	public List<ConfigVersionPublished> eventsFor(UUID versionId) {
		return this.events.stream().filter(event -> event.versionId().equals(versionId)).toList();
	}

}
