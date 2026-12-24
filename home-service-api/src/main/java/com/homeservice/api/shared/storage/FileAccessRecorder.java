package com.homeservice.api.shared.storage;

/**
 * Receives an event for every download-URL request for a sensitive or child-or-elderly file,
 * granted or denied. Extension point: the audit log (P0.11) supplies the real implementation by
 * defining a bean of this type, which replaces the default (a log line).
 * <p>
 * The event is recorded before the URL is returned. If recording throws, no URL is issued, so an
 * access is never granted without its record.
 */
@FunctionalInterface
public interface FileAccessRecorder {

	void record(FileAccessEvent event);

}
