package com.homeservice.api.support;

import org.springframework.stereotype.Component;

import com.homeservice.api.shared.storage.FileAccessEvent;
import com.homeservice.api.shared.storage.FileAccessRecorder;
import com.homeservice.api.shared.storage.FileClassification;
import com.homeservice.api.shared.storage.LoggingFileAccessRecorder;

/**
 * THE file access recorder (support.yaml MODULE DEPENDENCIES: support's bean replaces the storage
 * default). Every event keeps today's handling, the log line of {@link LoggingFileAccessRecorder}.
 * A GRANTED download of a CHILD_OR_ELDERLY file must also enter the access log, with the household
 * it belongs to; the event names only the owning record, and no module maps such a file to its
 * household yet (no file purpose is CHILD_OR_ELDERLY today), so it is refused: recording throws and
 * no URL is issued (fail closed). A refused download needs no entry (Q11: DENIED is logged only for
 * explicit reads of protected details, and the log line stays).
 * <p>
 * OPEN-QUESTION (P1.S0-C, Q11; https://github.com/zekariass/home-service/pull/95): the access-log
 * entry for a CHILD_OR_ELDERLY download comes with the first module that stores such files and
 * names their household (Follow-ups).
 */
@Component
class SupportFileAccessRecorder implements FileAccessRecorder {

	private final LoggingFileAccessRecorder logLine = new LoggingFileAccessRecorder();

	@Override
	public void record(FileAccessEvent event) {
		if (event.classification() == FileClassification.CHILD_OR_ELDERLY
				&& event.outcome() == FileAccessEvent.Outcome.GRANTED) {
			throw new IllegalStateException("A child-or-elderly download cannot be recorded in the access log yet");
		}
		this.logLine.record(event);
	}

}
