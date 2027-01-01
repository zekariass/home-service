package com.homeservice.api.shared.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The default {@link FileAccessRecorder} until the audit log (P0.11) exists: one log line per
 * access event, on the logger {@code com.homeservice.api.shared.storage.FileAccess}. The line
 * holds IDs and codes only, never personal data or the URL.
 */
public final class LoggingFileAccessRecorder implements FileAccessRecorder {

	static final String LOGGER_NAME = "com.homeservice.api.shared.storage.FileAccess";

	private static final Logger log = LoggerFactory.getLogger(LOGGER_NAME);

	@Override
	public void record(FileAccessEvent event) {
		log.info(
				"File access {}: file={} market={} purpose={} classification={} owner={}:{} actingAs={}:{} at={} urlExpiresAt={}",
				event.outcome(), event.fileId(), event.marketId(), event.purpose(), event.classification(),
				event.owner().type(), event.owner().id(), event.actingAs().type(), event.actingAs().id(),
				event.occurredAt(), event.urlExpiresAt());
	}

}
