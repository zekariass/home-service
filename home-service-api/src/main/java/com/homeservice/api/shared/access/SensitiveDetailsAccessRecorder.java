package com.homeservice.api.shared.access;

import java.util.List;

/**
 * SPI: writes accesses to sensitive household details into the access log (support.yaml, ACCESS
 * LOG). The support module implements it; other modules call
 * {@link SensitiveDetailsAccessLog}, never this directly.
 * <p>
 * It joins the caller's transaction, which must then be a read-write one, or runs in its own when
 * the caller has none. It never starts a nested one (a REQUIRES_NEW transaction inside another
 * holds a second connection). A caller inside a read-only transaction records after it, before the
 * response is returned.
 */
public interface SensitiveDetailsAccessRecorder {

	/**
	 * Records the accesses, in the current market.
	 * @throws RuntimeException if they cannot all be recorded; the caller then shows nothing
	 */
	void record(List<SensitiveDetailsAccess> accesses);

}
