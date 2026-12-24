package com.homeservice.api.administration.versioning;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Records every {@link ConfigVersionPublished} and {@link ConfigVersionArchived} as it is
 * published, synchronously inside the publishing transaction, so tests can check that a
 * transition published its event. Test-only bean.
 */
@Component
public class ConfigVersionEventRecorder {

	private final List<ConfigVersionPublished> published = new CopyOnWriteArrayList<>();

	private final List<ConfigVersionArchived> archived = new CopyOnWriteArrayList<>();

	@EventListener
	void on(ConfigVersionPublished event) {
		this.published.add(event);
	}

	@EventListener
	void on(ConfigVersionArchived event) {
		this.archived.add(event);
	}

	/** The publication events for one version. */
	public List<ConfigVersionPublished> publishedFor(UUID versionId) {
		return this.published.stream().filter(event -> event.versionId().equals(versionId)).toList();
	}

	/** The archiving events for one version. */
	public List<ConfigVersionArchived> archivedFor(UUID versionId) {
		return this.archived.stream().filter(event -> event.versionId().equals(versionId)).toList();
	}

}
