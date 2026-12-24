/**
 * <b>Private file storage</b>: personal documents (identity documents, police clearances, health
 * certificates) and evidence such as completion photos, kept in a private S3-compatible bucket
 * (Design §7.2, §7.3, §12.2, §15.5, §16).
 * <p>
 * <b>Published API</b> ({@code @NamedInterface("storage")}): {@link FileStorageService} and the
 * types it takes and returns, plus two extension points that later tasks plug into:
 * <ul>
 * <li>{@link FileAccessPolicy}: decides whether a download URL may be issued. The default denies
 * every sensitive and child-or-elderly file and allows a normal file only to its owner. P0.12
 * (identity and access) replaces it by defining its own bean; a policy from any other package
 * stops the application from starting.</li>
 * <li>{@link FileAccessRecorder}: receives an event for every download-URL request for a
 * sensitive or child-or-elderly file, granted or denied. The default writes a log line; P0.11's
 * audit log replaces it by defining its own bean.</li>
 * </ul>
 * <b>Usage.</b> Call {@link FileStorageService} from inside a market scope and outside any
 * transaction: each of its row writes must commit on its own, so every method except
 * {@code find} throws {@link IllegalStateException} when a transaction is active. Run your own
 * transaction before or after, and keep the returned file ID in your records.
 * <p>
 * <b>Properties.</b>
 * <ul>
 * <li>Buckets are private. Objects are reachable only through short-lived presigned URLs, which
 * are issued only by {@link FileStorageService} after the access policy allows it. The object
 * store port itself is internal, so no other module can presign a URL around the policy.</li>
 * <li>Content types are detected from the bytes, never taken from the client. Executables,
 * markup and files carrying a second format (polyglots) are rejected. The PDF active-content
 * check is a best-effort filter, not a guarantee: it does not parse compressed object streams,
 * so PDF parsing or content disarm plus a malware scan is still needed before staff download
 * sensitive files (see {@code ContentInspector}).</li>
 * <li>A presigned upload URL is bound to the declared size, type and SHA-256, so re-using it
 * cannot replace content that was already validated.</li>
 * <li>Storage keys are random. They never contain a file name, user input or personal data.</li>
 * <li>Every file has a classification (Design §15.5) and a retention date computed from it;
 * {@link FileStorageService#purgeExpired(int)} deletes files past it.</li>
 * </ul>
 */
@NamedInterface("storage")
@NullMarked
package com.homeservice.api.shared.storage;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
